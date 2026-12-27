package web.github;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import web.rest.HttpJson;

/*
    Integração REST com o GitHub (feita à mão com HttpClient, sem bibliotecas do GitHub nem de OAuth).

    OAuth 2.0 (fluxo "authorization code" de uma OAuth App, com client secret, state e PKCE):
    1. authorizationUrl(): GET https://github.com/login/oauth/authorize
           ?client_id&redirect_uri&state&code_challenge&code_challenge_method=S256   (sem "scope":
           o token só tem acesso a informação pública, o mínimo necessário para pesquisar código)
    2. O GitHub redireciona para redirect_uri?code=...&state=...
    3. exchangeCode(): POST https://github.com/login/oauth/access_token (formulário)
           client_id, client_secret, code, redirect_uri, code_verifier
           com "Accept: application/json" -> {"access_token": "...", "token_type": "bearer", "scope": ""}
           (num erro o GitHub responde 200 com {"error": ..., "error_description": ...})

    Pesquisa de código (endpoint /search/code, exige autenticação, 10 pedidos por minuto):
       GET https://api.github.com/search/code?q=<termos>&per_page=5
       Authorization: Bearer <token>, Accept: application/vnd.github+json, X-GitHub-Api-Version: 2026-03-10
       -> {"total_count": N, "items": [{"name", "path", "html_url", "repository": {"full_name"}}, ...]}
    Indexa-se o html_url (página HTML do ficheiro no GitHub): o URL "raw" é texto simples e os
    Downloaders da meta 1 só indexam páginas HTML.
*/
@Component
public class GitHubClient {

    // Um ficheiro encontrado na pesquisa
    public record CodeFile(String repository, String path, String htmlUrl) {
    }

    private final HttpJson http;
    private final String authorizeUrl;
    private final String tokenUrl;
    private final String apiUrl;
    private final String apiVersion;
    private final String clientId;
    private final String clientSecret;
    private final Duration timeout;

    public GitHubClient(HttpJson http,
                        @Value("${googol.github.authorize-url}") String authorizeUrl,
                        @Value("${googol.github.token-url}") String tokenUrl,
                        @Value("${googol.github.api-url}") String apiUrl,
                        @Value("${googol.github.api-version}") String apiVersion,
                        @Value("${googol.github.client-id:}") String clientId,
                        @Value("${googol.github.client-secret:}") String clientSecret,
                        @Value("${googol.github.timeout-ms}") long timeoutMs) {
        this.http = http;
        this.authorizeUrl = authorizeUrl;
        this.tokenUrl = tokenUrl;
        this.apiUrl = apiUrl;
        this.apiVersion = apiVersion;
        this.clientId = clientId.trim();
        this.clientSecret = clientSecret.trim();
        this.timeout = Duration.ofMillis(timeoutMs);
    }

    // Sem client id/secret (OAuth App por registar) a integração fica desativada
    public boolean configured() {
        return !clientId.isEmpty() && !clientSecret.isEmpty();
    }

    // Passo 1: endereço da página de autorização do GitHub
    public String authorizationUrl(String redirectUri, String state, String codeChallenge) {
        return authorizeUrl
                + "?client_id=" + encode(clientId)
                + "&redirect_uri=" + encode(redirectUri)
                + "&state=" + encode(state)
                + "&code_challenge=" + encode(codeChallenge)
                + "&code_challenge_method=S256"
                + "&allow_signup=true";
    }

    // Passo 3: troca o código (uso único, válido 10 minutos) pelo token de acesso
    public String exchangeCode(String code, String codeVerifier, String redirectUri) throws GitHubException {
        String form = "client_id=" + encode(clientId)
                + "&client_secret=" + encode(clientSecret)
                + "&code=" + encode(code)
                + "&redirect_uri=" + encode(redirectUri)
                + "&code_verifier=" + encode(codeVerifier);
        HttpRequest request = HttpRequest.newBuilder(URI.create(tokenUrl))
                .timeout(timeout)
                .header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpJson.Response r = send(request);
        JsonNode answer = http.parse(r.body());
        String token = answer.path("access_token").asString("");
        if (!r.ok() || token.isBlank()) {
            String error = answer.path("error").asString("HTTP " + r.status());
            throw new GitHubException("token exchange failed: " + error + " "
                    + answer.path("error_description").asString(""),
                    "o GitHub recusou a autorização (código inválido ou expirado)", false);
        }
        return token;
    }

    // Pesquisa ficheiros que contenham os termos (no máximo "count")
    public List<CodeFile> searchCode(String token, String terms, int count) throws GitHubException {
        String q = terms.trim();
        if (q.length() > 256) { // limite do GitHub para o parâmetro q
            q = q.substring(0, 256);
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(apiUrl + "/search/code?q=" + encode(q)
                        + "&per_page=" + count))
                .timeout(timeout)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", apiVersion)
                .GET()
                .build();
        HttpJson.Response r = send(request);
        if (!r.ok()) {
            String detail = "code search failed: HTTP " + r.status() + " " + http.errorMessage(r);
            throw switch (r.status()) {
                case 401 -> new GitHubException(detail, "a sessão do GitHub expirou (inicie sessão de novo)", true);
                case 403, 429 -> new GitHubException(detail,
                        "foi atingido o limite de pesquisas de código do GitHub (10 por minuto); tente daqui a um minuto", false);
                case 422 -> new GitHubException(detail, "o GitHub não aceitou estes termos de pesquisa", false);
                default -> new GitHubException(detail, "o GitHub devolveu um erro (HTTP " + r.status() + ")", false);
            };
        }
        List<CodeFile> files = new ArrayList<>();
        for (JsonNode item : http.parse(r.body()).path("items")) {
            String url = item.path("html_url").asString("");
            if (url.startsWith("https://") && files.size() < count) {
                files.add(new CodeFile(item.path("repository").path("full_name").asString(""),
                        item.path("path").asString(""), url));
            }
        }
        return files;
    }

    private HttpJson.Response send(HttpRequest request) throws GitHubException {
        try {
            return http.send(request);
        } catch (HttpJson.NetworkException e) {
            throw new GitHubException("GitHub: " + e.getMessage(), "o GitHub não respondeu", false);
        }
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
