package web.service;

import common.Config;
import common.Stats;
import gateway.NoBarrelAvailableException;
import gateway.StatsListener;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import web.websocket.StatsEndpoint;
import web.websocket.StatsMessage;

import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/*
    Estatísticas em tempo real: liga o callback RMI da Gateway (meta 1) aos browsers (WebSocket).

        Gateway --statsUpdated() por RMI--> StatsService --broadcast--> StatsEndpoint --WebSocket--> browsers

    - O servidor web é um objeto remoto (StatsListener), exportado ao arrancar, e subscreve-se na
      Gateway UMA vez (não uma vez por browser). A Gateway só chama statsUpdated() quando as
      estatísticas mudam; o StatsEndpoint ainda ignora mensagens iguais à anterior. Não há polling.
    - statsUpdated() é chamado numa thread do RMI e só entrega o trabalho à thread "stats-broadcast":
      um browser lento nunca atrasa a Gateway (que avisa todos os clientes pela mesma thread).
    - Verificação da ligação (thread "stats-monitor", de web.stats.check.ms em web.stats.check.ms):
      faz ping() à Gateway, como o cliente de consola no ecrã de estatísticas. O ping não traz
      estatísticas: serve só para detetar que a Gateway caiu ou reiniciou (a subscrição perdeu-se).
        * Gateway em baixo: os browsers recebem gatewayAvailable=false (aviso na página).
        * Gateway de volta ou reiniciada (o GatewayService trocou a referência, "generation" mudou):
          subscreve de novo; a Gateway envia logo as estatísticas atuais.
*/
@Service
public class StatsService implements StatsListener {

    private final GatewayService gatewayService;
    private final long checkMs;
    private final ObjectMapper json = JsonMapper.builder().build();

    private final ScheduledExecutorService monitor = Executors.newSingleThreadScheduledExecutor(
            r -> daemon(r, "stats-monitor"));
    private final ExecutorService broadcaster = Executors.newSingleThreadExecutor(
            r -> daemon(r, "stats-broadcast"));

    // Stub do próprio servidor web (o que a Gateway guarda para chamar statsUpdated)
    private StatsListener self;

    // Referência da Gateway em que está subscrito (-1 = não subscrito)
    private long subscribedGeneration = -1;
    private boolean gatewayAvailable = false;

    // Últimas estatísticas recebidas (mostradas, com aviso, se a Gateway cair)
    private volatile Stats lastStats = new Stats(List.of(), List.of());

    public StatsService(Config config, GatewayService gatewayService) {
        this.gatewayService = gatewayService;
        this.checkMs = config.getInt("web.stats.check.ms");
    }

    // Arranque: exporta o objeto remoto e começa a verificar a ligação (a primeira verificação já subscreve)
    @EventListener(ApplicationReadyEvent.class)
    public void start() throws RemoteException {
        StatsEndpoint.reset();
        self = (StatsListener) UnicastRemoteObject.exportObject(this, 0);
        monitor.scheduleWithFixedDelay(this::checkGateway, 0, checkMs, TimeUnit.MILLISECONDS);
    }

    // Callback da Gateway (thread do RMI): passa o envio à thread de broadcast e regressa logo
    @Override
    public void statsUpdated(Stats stats) {
        lastStats = stats;
        broadcaster.submit(() -> publish(StatsMessage.of(stats, true)));
    }

    // Corre na thread "stats-monitor" (nunca em paralelo consigo própria)
    private void checkGateway() {
        try {
            gatewayService.call(g -> {
                g.ping();
                return null;
            }, false);
            if (gatewayService.generation() != subscribedGeneration) {
                gatewayService.call(g -> {
                    g.subscribeStats(self);
                    return null;
                }, false);
                subscribedGeneration = gatewayService.generation();
                System.out.println("Subscribed to Gateway statistics");
            }
            gatewayAvailable = true;
        } catch (GatewayUnavailableException e) {
            subscribedGeneration = -1;
            // Avisa os browsers (só uma vez: o StatsEndpoint não repete mensagens iguais)
            Stats known = lastStats;
            broadcaster.submit(() -> publish(StatsMessage.of(known, false)));
            if (gatewayAvailable) {
                System.out.println("Lost connection to Gateway: statistics will resume when it is back");
            }
            gatewayAvailable = false;
        } catch (NoBarrelAvailableException e) {
            // ping e subscribeStats não lançam esta exceção
        } catch (RuntimeException e) {
            // Nunca deixa morrer a thread de verificação
            System.out.println("Unexpected error while checking the Gateway: " + e);
        }
    }

    // Converte para JSON e envia a todos os browsers
    private void publish(StatsMessage message) {
        try {
            StatsEndpoint.broadcast(json.writeValueAsString(message));
        } catch (RuntimeException e) {
            System.out.println("Could not send statistics to the browsers: " + e);
        }
    }

    // Paragem do servidor web: para as threads e deixa de ser objeto remoto (a Gateway retira-o da
    // lista quando o próximo envio falhar)
    @PreDestroy
    public void stop() {
        monitor.shutdownNow();
        broadcaster.shutdownNow();
        try {
            UnicastRemoteObject.unexportObject(this, true);
        } catch (NoSuchObjectException e) {
            // não chegou a ser exportado
        }
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }
}
