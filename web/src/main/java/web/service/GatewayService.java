package web.service;

import common.Config;
import common.SearchResult;
import common.Stats;
import gateway.GatewayInterface;
import gateway.NoBarrelAvailableException;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.util.List;

/*
    Model do MVC: ponte entre o servidor web e a Gateway da meta 1, por RMI.
    O servidor web é mais um cliente da Gateway (como o client.Client), por isso os utilizadores da
    web e da consola veem a mesma informação.

    - Onde está a Gateway: gateway.host, gateway.port e gateway.name do googol.properties (a Gateway
      pode estar noutra máquina; nunca se usa "localhost" fixo).
    - Failover: todos os pedidos passam por call(). Se a Gateway não responder, procura-a de novo no
      registry e repete o MESMO pedido, de web.retry.ms em web.retry.ms, até web.retry.attempts
      tentativas; depois lança GatewayUnavailableException. Uma referência antiga que falha (Gateway
      reiniciada) é trocada logo, sem contar como tentativa.
    - Concorrência: é um bean singleton partilhado por todas as threads do Tomcat (uma por pedido
      HTTP). A referência remota é volatile e só é trocada sob o lock do serviço.
*/
@Service
public class GatewayService {

    // Pedido à Gateway: o failover repete-o tal e qual noutra tentativa
    public interface GatewayCall<T> {
        T call(GatewayInterface gateway) throws RemoteException, NoBarrelAvailableException;
    }

    private final String gatewayHost;
    private final int gatewayPort;
    private final String gatewayName;
    private final long retryMs;
    private final int retryAttempts;

    // Referência remota atual (null = procurar no registry no próximo pedido)
    private volatile GatewayInterface gateway;

    // Número de vezes que a Gateway foi procurada no registry. Muda quando a referência é trocada
    // (Gateway reiniciada ou de volta): o StatsService usa-o para saber que tem de subscrever de novo.
    private volatile long generation = 0;

    public GatewayService(Config config) {
        this.gatewayHost = config.get("gateway.host");
        this.gatewayPort = config.getInt("gateway.port");
        this.gatewayName = config.get("gateway.name");
        this.retryMs = config.getInt("web.retry.ms");
        this.retryAttempts = Math.max(1, config.getInt("web.retry.attempts"));
    }

    // ------------------------------------------------------------------ Operações da Gateway

    public GatewayInterface.IndexResult indexUrl(String url)
            throws GatewayUnavailableException, NoBarrelAvailableException {
        return call(g -> g.indexUrl(url));
    }

    // Página "page" (a começar em 0) de 10 resultados com todos os termos, por relevância
    public List<SearchResult> search(String query, int page)
            throws GatewayUnavailableException, NoBarrelAvailableException {
        return call(g -> g.search(query, page));
    }

    public List<String> getBacklinks(String url) throws GatewayUnavailableException, NoBarrelAvailableException {
        return call(g -> g.getBacklinks(url));
    }

    public Stats getStats() throws GatewayUnavailableException, NoBarrelAvailableException {
        return call(GatewayInterface::getStats);
    }

    // ------------------------------------------------------------------ Ligação e failover

    // Ao arrancar, tenta ligar-se uma vez só para informar no log. Não é obrigatório: se a Gateway
    // ainda não estiver ativa, a ligação é feita no primeiro pedido.
    @EventListener(ApplicationReadyEvent.class)
    public void checkConnection() {
        try {
            gateway().ping();
            System.out.println("Connected to Gateway at " + gatewayHost + ":" + gatewayPort);
        } catch (RemoteException | NotBoundException e) {
            clear(gateway);
            System.out.println("Gateway not available at " + gatewayHost + ":" + gatewayPort
                    + " (will connect on the first request)");
        }
    }

    // Referência para a Gateway (procura-a no registry se ainda não a tiver)
    private synchronized GatewayInterface gateway() throws RemoteException, NotBoundException {
        GatewayInterface g = gateway;
        if (g == null) {
            g = (GatewayInterface) LocateRegistry.getRegistry(gatewayHost, gatewayPort).lookup(gatewayName);
            gateway = g;
            generation++;
        }
        return g;
    }

    // Identifica a referência atual (ver "generation")
    public long generation() {
        return generation;
    }

    // Esquece a referência que falhou (só se ainda for a atual: outra thread pode já ter obtido uma nova)
    private synchronized void clear(GatewayInterface failed) {
        if (gateway == failed) {
            gateway = null;
        }
    }

    // Faz o pedido com failover. NoBarrelAvailableException não é repetida: a Gateway está a
    // funcionar e a mensagem é para o utilizador.
    public <T> T call(GatewayCall<T> request) throws GatewayUnavailableException, NoBarrelAvailableException {
        return call(request, true);
    }

    // logFailure = false: não escreve no log quando desiste (a verificação periódica das estatísticas
    // escreve ela própria uma única linha quando perde a ligação)
    public <T> T call(GatewayCall<T> request, boolean logFailure)
            throws GatewayUnavailableException, NoBarrelAvailableException {
        int failures = 0;
        while (true) {
            GatewayInterface g = gateway;
            boolean fresh = g == null;
            try {
                if (fresh) {
                    g = gateway();
                }
                return request.call(g);
            } catch (RemoteException | NotBoundException e) {
                clear(g);
                if (!fresh) {
                    continue; // referência antiga (Gateway reiniciada): procura de novo sem esperar
                }
                failures++;
                if (failures >= retryAttempts) {
                    if (logFailure) {
                        System.out.println("Gateway unavailable after " + retryAttempts + " attempts");
                    }
                    throw new GatewayUnavailableException(
                            "A Gateway não está disponível de momento. Tente de novo dentro de alguns segundos.");
                }
                try {
                    Thread.sleep(retryMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new GatewayUnavailableException("Pedido interrompido.");
                }
            }
        }
    }
}
