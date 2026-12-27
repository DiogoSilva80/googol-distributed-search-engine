package web.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.server.standard.ServerEndpointExporter;

/*
    Ativa os endpoints WebSocket da API Jakarta (anotação @ServerEndpoint, como nos slides t15).
    O ServerEndpointExporter regista no Tomcat embutido as classes anotadas com @ServerEndpoint.
*/
@Configuration
public class WebSocketConfig {

    @Bean
    public ServerEndpointExporter serverEndpointExporter() {
        return new ServerEndpointExporter();
    }
}
