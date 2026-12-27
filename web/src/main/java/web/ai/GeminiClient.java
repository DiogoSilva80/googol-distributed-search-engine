package web.ai;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import web.rest.HttpJson;

/*
    IA de reserva: Google Gemini (API REST "generateContent"). Só é usada quando o OpenRouter falha
    (utilizador sem sessão no OpenRouter, limite atingido, erro ou timeout).

    POST https://generativelanguage.googleapis.com/v1beta/models/<modelo>:generateContent
    Cabeçalho "x-goog-api-key: <chave>" (chave do servidor, em chaves.properties)
    {"systemInstruction": {"parts": [{"text": ...}]},
     "contents": [{"role": "user", "parts": [{"text": ...}]}],
     "generationConfig": {"maxOutputTokens": ...}}
    -> o texto está em candidates[0].content.parts[*].text

    Sem chave configurada, fica desativada (a página explica que a análise não está disponível).
*/
@Component
public class GeminiClient {

    private final HttpJson http;
    private final String apiUrl;
    private final String model;
    private final String key;
    private final Duration timeout;
    private final int maxTokens;

    public GeminiClient(HttpJson http,
                        @Value("${googol.ai.gemini.api-url}") String apiUrl,
                        @Value("${googol.ai.gemini.model}") String model,
                        @Value("${googol.ai.gemini.key:}") String key,
                        @Value("${googol.ai.timeout-ms}") long timeoutMs,
                        @Value("${googol.ai.max-tokens}") int maxTokens) {
        this.http = http;
        this.apiUrl = apiUrl;
        this.model = model;
        this.key = key.trim();
        this.timeout = Duration.ofMillis(timeoutMs);
        this.maxTokens = maxTokens;
    }

    public boolean configured() {
        return !key.isEmpty();
    }

    public String model() {
        return model;
    }

    public String generate(String system, String user) throws AiException {
        if (!configured()) {
            throw new AiException("Gemini key not configured", "a IA de reserva não está configurada", false);
        }
        ObjectNode body = http.object();
        body.putObject("systemInstruction").putArray("parts").addObject().put("text", system);
        ObjectNode content = body.putArray("contents").addObject().put("role", "user");
        content.putArray("parts").addObject().put("text", user);
        body.putObject("generationConfig").put("maxOutputTokens", maxTokens);

        HttpRequest request = HttpRequest.newBuilder(URI.create(apiUrl + "/models/" + model + ":generateContent"))
                .timeout(timeout)
                .header("x-goog-api-key", key)
                .header("Content-Type", "application/json")
                .POST(http.body(body))
                .build();
        HttpJson.Response r;
        try {
            r = http.send(request);
        } catch (HttpJson.NetworkException e) {
            throw new AiException("Gemini: " + e.getMessage(), "o Gemini não respondeu", false);
        }
        if (!r.ok()) {
            String detail = "Gemini failed: HTTP " + r.status() + " " + http.errorMessage(r);
            String reason = switch (r.status()) {
                case 400, 401, 403 -> "o Gemini recusou a chave configurada no servidor";
                case 429 -> "foi atingido o limite de pedidos gratuitos do Gemini";
                default -> "o Gemini devolveu um erro (HTTP " + r.status() + ")";
            };
            throw new AiException(detail, reason, false);
        }
        // Junta as partes de texto da primeira resposta (ignora as partes de "raciocínio", thought=true)
        StringBuilder text = new StringBuilder();
        for (JsonNode part : http.parse(r.body()).path("candidates").path(0).path("content").path("parts")) {
            if (!part.path("thought").asBoolean(false)) {
                text.append(part.path("text").asString(""));
            }
        }
        if (text.isEmpty()) {
            throw new AiException("Gemini: empty answer", "o Gemini devolveu uma resposta vazia", false);
        }
        return text.toString().trim();
    }
}
