package web.rest;

import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/*
    Pedidos REST feitos "à mão" com o cliente HTTP do Java (java.net.http.HttpClient), como pede o
    enunciado (sem bibliotecas que escondam os pedidos). Cada serviço (OpenRouter, Gemini, GitHub)
    monta o seu HttpRequest: URL, método, cabeçalhos e corpo JSON ficam visíveis no código.

    Esta classe só tem o que é comum: um HttpClient partilhado (é thread-safe), o envio e a leitura
    do JSON (com o Jackson, que já vem com o Spring Boot; serve só para converter texto <-> JSON).
*/
@Component
public class HttpJson {

    // Resposta HTTP: código e corpo (texto)
    public record Response(int status, String body) {

        public boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    // Falha de rede (sem resposta HTTP): servidor inacessível, timeout, ligação cortada
    public static class NetworkException extends Exception {
        public NetworkException(String message) {
            super(message);
        }
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final ObjectMapper json = JsonMapper.builder().build();

    public ObjectNode object() {
        return json.createObjectNode();
    }

    // Corpo JSON de um pedido POST
    public HttpRequest.BodyPublisher body(JsonNode node) {
        return HttpRequest.BodyPublishers.ofString(json.writeValueAsString(node), StandardCharsets.UTF_8);
    }

    // Envia o pedido e devolve a resposta (qualquer código HTTP); só lança exceção sem resposta
    public Response send(HttpRequest request) throws NetworkException {
        try {
            HttpResponse<String> r = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Response(r.statusCode(), r.body());
        } catch (HttpTimeoutException e) {
            throw new NetworkException("no answer within the time limit");
        } catch (IOException e) {
            throw new NetworkException("connection failed (" + e.getClass().getSimpleName() + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NetworkException("interrupted");
        }
    }

    // Lê o corpo como JSON (um corpo inválido dá um nó vazio, nunca exceção)
    public JsonNode parse(String body) {
        try {
            return json.readTree(body == null ? "" : body);
        } catch (JacksonException e) {
            return json.missingNode();
        }
    }

    // Mensagem de erro de uma resposta JSON do tipo {"error": {"message": "..."}} (OpenRouter, Google, ...)
    public String errorMessage(Response r) {
        JsonNode error = parse(r.body()).path("error");
        String message = error.isObject() ? error.path("message").asString("") : error.asString("");
        if (message.isBlank()) {
            message = parse(r.body()).path("message").asString(""); // formato do GitHub
        }
        message = message.replaceAll("\\s+", " ").trim();
        return message.length() > 200 ? message.substring(0, 200) + "..." : message;
    }
}
