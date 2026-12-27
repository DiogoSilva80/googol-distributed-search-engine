package web.ai;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import web.rest.HttpJson;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/*
    IA principal: OpenRouter (API REST compatível com o "chat completions" da OpenAI).
    Cada utilizador entra com a sua conta por OAuth 2.0 com PKCE e o OpenRouter devolve uma chave
    só dele, que fica na sessão do servidor (nunca no browser nem em ficheiros).

    1. authorizationUrl(): o browser é redirecionado para
       GET https://openrouter.ai/auth?callback_url=...&code_challenge=...&code_challenge_method=S256&state=...
    2. O utilizador autoriza e o OpenRouter redireciona para callback_url?code=...&state=...
    3. exchangeCode(): POST https://openrouter.ai/api/v1/auth/keys
       {"code": ..., "code_verifier": ..., "code_challenge_method": "S256"}  ->  {"key": "sk-or-..."}
    4. chat(): POST https://openrouter.ai/api/v1/chat/completions com "Authorization: Bearer <chave>"
       {"model": ..., "messages": [{"role": "system", ...}, {"role": "user", ...}], "max_tokens": ...}
       -> o texto está em choices[0].message.content

    Os modelos ":free" não gastam créditos, mas têm limites (sem créditos comprados: 50 pedidos por
    dia e 20 por minuto). Além disso, cada modelo gratuito é servido por um fornecedor que pode estar
    sobrecarregado (429 "Provider returned error"). Por isso o pedido leva também "models": a lista de
    modelos GRATUITOS que o próprio OpenRouter tenta, por ordem, se o primeiro falhar; a resposta indica
    em "model" o modelo que respondeu. Se todos falharem, o servidor usa a IA de reserva (Gemini).
*/
@Component
public class OpenRouterClient {

    private final HttpJson http;
    private final String authUrl;
    private final String apiUrl;
    private final String model;
    private final List<String> fallbackModels;
    private final String keyExpiration;
    private final Duration timeout;
    private final int maxTokens;

    public OpenRouterClient(HttpJson http,
                            @Value("${googol.ai.openrouter.auth-url}") String authUrl,
                            @Value("${googol.ai.openrouter.api-url}") String apiUrl,
                            @Value("${googol.ai.openrouter.model}") String model,
                            @Value("${googol.ai.openrouter.fallback-models:}") String fallbackModels,
                            @Value("${googol.ai.openrouter.key-expiration}") String keyExpiration,
                            @Value("${googol.ai.timeout-ms}") long timeoutMs,
                            @Value("${googol.ai.max-tokens}") int maxTokens) {
        this.http = http;
        this.authUrl = authUrl;
        this.apiUrl = apiUrl;
        this.model = model;
        this.fallbackModels = Arrays.stream(fallbackModels.split(","))
                .map(String::trim).filter(s -> !s.isEmpty() && !s.equals(model)).toList();
        this.keyExpiration = keyExpiration;
        this.timeout = Duration.ofMillis(timeoutMs);
        this.maxTokens = maxTokens;
    }

    public String model() {
        return model;
    }

    // Passo 1: endereço da página de autorização do OpenRouter
    public String authorizationUrl(String callbackUrl, String codeChallenge, String state) {
        return authUrl
                + "?callback_url=" + encode(callbackUrl)
                + "&code_challenge=" + encode(codeChallenge)
                + "&code_challenge_method=S256"
                + "&state=" + encode(state)
                // A chave criada expira sozinha (não fica válida para sempre se a sessão for esquecida)
                + "&expiration=" + encode(keyExpiration)
                + "&key_label=" + encode("Googol");
    }

    // Passo 3: troca o código (de uso único, válido 10 minutos) pela chave do utilizador
    public String exchangeCode(String code, String codeVerifier) throws AiException {
        ObjectNode body = http.object()
                .put("code", code)
                .put("code_verifier", codeVerifier)
                .put("code_challenge_method", "S256");
        HttpRequest request = HttpRequest.newBuilder(URI.create(apiUrl + "/auth/keys"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(http.body(body))
                .build();
        HttpJson.Response r = send(request, "key exchange");
        if (!r.ok()) {
            throw new AiException("key exchange failed: HTTP " + r.status() + " " + http.errorMessage(r),
                    "o OpenRouter recusou a autorização (código inválido ou expirado)", false);
        }
        String key = http.parse(r.body()).path("key").asString("");
        if (key.isBlank()) {
            throw new AiException("key exchange: no key in the answer", "o OpenRouter não devolveu a chave", false);
        }
        return key;
    }

    // Texto gerado e o modelo que o gerou (pode ser um dos modelos de reserva)
    public record Reply(String text, String model) {
    }

    // Passo 4: pede o texto ao modelo, com a chave do utilizador
    public Reply chat(String key, String system, String user) throws AiException {
        ObjectNode body = http.object().put("model", model).put("max_tokens", maxTokens);
        if (!fallbackModels.isEmpty()) {
            // Modelos tentados pelo OpenRouter, por ordem, se o primeiro falhar (só modelos gratuitos)
            ArrayNode models = body.putArray("models");
            models.add(model);
            fallbackModels.forEach(models::add);
        }
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", system);
        messages.addObject().put("role", "user").put("content", user);

        HttpRequest request = HttpRequest.newBuilder(URI.create(apiUrl + "/chat/completions"))
                .timeout(timeout)
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                // Cabeçalhos opcionais que identificam a aplicação no OpenRouter
                .header("X-OpenRouter-Title", "Googol")
                .POST(http.body(body))
                .build();
        HttpJson.Response r = send(request, "chat");
        if (!r.ok()) {
            throw failure(r);
        }
        var json = http.parse(r.body());
        String text = json.path("choices").path(0).path("message").path("content").asString("");
        if (text.isBlank()) {
            // Ex.: um modelo que "pensa" gastou o limite de tokens no raciocínio (finish_reason "length")
            throw new AiException("chat: empty answer (model " + json.path("model").asString("?")
                    + ", finish_reason " + json.path("choices").path(0).path("finish_reason").asString("?")
                    + ", reasoning tokens " + json.path("usage").path("completion_tokens_details")
                    .path("reasoning_tokens").asString("?") + ")",
                    "o OpenRouter devolveu uma resposta vazia", false);
        }
        return new Reply(text.trim(), json.path("model").asString(model));
    }

    private HttpJson.Response send(HttpRequest request, String what) throws AiException {
        try {
            return http.send(request);
        } catch (HttpJson.NetworkException e) {
            throw new AiException(what + ": " + e.getMessage(), "o OpenRouter não respondeu", false);
        }
    }

    // Converte o código HTTP de erro num motivo para o utilizador
    private AiException failure(HttpJson.Response r) {
        String detail = "chat failed: HTTP " + r.status() + " " + http.errorMessage(r);
        return switch (r.status()) {
            case 401, 403 -> new AiException(detail, "a chave do OpenRouter já não é válida (inicie sessão de novo)", true);
            case 402 -> new AiException(detail, "a conta do OpenRouter não tem créditos", false);
            // 429 com "provider_code" (ou "Provider returned error"): o fornecedor do modelo está
            // sobrecarregado; sem isso, é o limite de pedidos gratuitos da conta (por minuto ou por dia)
            case 429 -> new AiException(detail, providerBusy(r)
                    ? "os modelos gratuitos do OpenRouter estão sobrecarregados neste momento"
                    : "foi atingido o limite de pedidos gratuitos do OpenRouter", false);
            case 408, 504, 524 -> new AiException(detail, "o OpenRouter não respondeu a tempo", false);
            default -> new AiException(detail, "o OpenRouter devolveu um erro (HTTP " + r.status() + ")", false);
        };
    }

    private boolean providerBusy(HttpJson.Response r) {
        try {
            var error = http.parse(r.body()).path("error");
            return !error.path("metadata").path("provider_code").isMissingNode()
                    || !error.path("metadata").path("provider_name").isMissingNode()
                    || error.path("message").asString("").toLowerCase().contains("provider");
        } catch (RuntimeException e) {
            return false; // corpo que não é JSON
        }
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
