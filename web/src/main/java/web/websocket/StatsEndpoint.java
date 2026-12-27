package web.websocket;

import jakarta.websocket.CloseReason;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/*
    Endpoint WebSocket das estatísticas (ws://servidor/ws/stats, ou wss:// com HTTPS).

    - O browser abre a ligação na página /stats e fica à escuta: o servidor envia uma mensagem JSON
      sempre que as estatísticas mudam (push). Não há polling nem meta-refresh.
    - Como nos slides t15, o Tomcat cria uma instância desta classe por ligação; por isso a lista de
      sessões e a última mensagem são estáticas (partilhadas por todas as ligações).
    - @OnOpen envia logo a última mensagem: quem abre a página vê o estado atual sem esperar pela
      próxima mudança.
    - Concorrência: broadcast() e o envio no @OnOpen são feitos sob o mesmo lock. Assim cada ligação
      recebe as mensagens pela ordem certa e nunca há dois envios em simultâneo na mesma sessão
      (a API não o permite). Só a thread de broadcast do StatsService e as threads de abertura de
      ligações usam este lock; os pedidos HTTP e as chamadas RMI da Gateway nunca ficam à espera dele.
    - @Component só para o Spring Boot detetar a classe (o ServerEndpointExporter regista-a no Tomcat).
*/
@Component
@ServerEndpoint("/ws/stats")
public class StatsEndpoint {

    // Tempo máximo de um envio para um browser lento antes de desistir dessa ligação (milissegundos)
    private static final long SEND_TIMEOUT_MS = 5000;

    private static final Set<Session> sessions = new CopyOnWriteArraySet<>();
    private static final Object lock = new Object();

    // Última mensagem enviada (JSON), ou null se ainda não houver estatísticas
    private static String last = null;

    @OnOpen
    public void onOpen(Session session) {
        // Propriedade do Tomcat: limite de tempo de um envio bloqueante
        session.getUserProperties().put("org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT", SEND_TIMEOUT_MS);
        synchronized (lock) {
            sessions.add(session);
            if (last != null) {
                send(session, last);
            }
        }
    }

    @OnClose
    public void onClose(Session session) {
        sessions.remove(session);
    }

    @OnError
    public void onError(Session session, Throwable error) {
        // Ligação que falhou (ex.: browser fechado sem aviso): deixa de lhe enviar
        sessions.remove(session);
    }

    // Envia a mensagem a todos os browsers ligados, só se for diferente da última
    public static void broadcast(String message) {
        synchronized (lock) {
            if (message.equals(last)) {
                return;
            }
            last = message;
            for (Session session : sessions) {
                send(session, message);
            }
        }
    }

    // Esquece a última mensagem (arranque do serviço de estatísticas)
    public static void reset() {
        synchronized (lock) {
            last = null;
        }
    }

    // Número de browsers ligados (para os logs e para os testes)
    public static int connections() {
        return sessions.size();
    }

    // Envia a uma ligação; se falhar, fecha-a e deixa de lhe enviar
    private static void send(Session session, String message) {
        try {
            session.getBasicRemote().sendText(message);
        } catch (IOException | IllegalStateException e) {
            sessions.remove(session);
            try {
                session.close(new CloseReason(CloseReason.CloseCodes.GOING_AWAY, "send failed"));
            } catch (IOException | IllegalStateException ignored) {
                // já estava fechada
            }
        }
    }
}
