package web.github;

import gateway.GatewayInterface;
import gateway.NoBarrelAvailableException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import web.auth.OAuthSession;
import web.auth.Pkce;
import web.controller.SearchController;
import web.service.GatewayService;
import web.service.GatewayUnavailableException;

import java.io.Serializable;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/*
    GitHub: login por OAuth 2.0 e indexação de ficheiros que contenham os termos da pesquisa.

      GET  /auth/github/login?returnTo=...     guarda state e code_verifier na sessão e redireciona para o GitHub
      GET  /auth/github/callback?code&state    confirma o state, troca o código pelo token (com o client
                                               secret e o code_verifier) e guarda o token na sessão
      POST /auth/github/logout                 retira o token da sessão
      POST /github/index  (q, page)            pesquisa no GitHub (/search/code) os ficheiros com os termos
                                               e pede à Gateway a indexação dos URLs dos 5 primeiros

    Sem sessão no GitHub, o POST /github/index guarda o pedido na sessão (PENDING) e faz primeiro o
    login; o callback, depois de obter o token, faz a indexação pendente (basta um clique).

    O token fica SÓ na sessão do servidor. Todas as respostas são redirects para a página de
    resultados (Post/Redirect/Get), com o resultado em atributos flash.
*/
@Controller
public class GitHubController {

    // Atributo da sessão com o token de acesso do utilizador
    public static final String TOKEN = "github.token";
    private static final String PROVIDER = "github";
    // Atributo da sessão com o pedido de indexação feito antes do login
    private static final String PENDING = "github.pending";

    // Pedido de indexação à espera do login
    record Pending(String query, String back) implements Serializable {
    }

    // Um ficheiro enviado para indexação e a resposta da Gateway (Serializable: vai num atributo flash)
    public record IndexedFile(String repository, String path, String url, String result, boolean ok)
            implements Serializable {
    }

    private final GitHubClient github;
    private final GatewayService gatewayService;
    private final int files;

    public GitHubController(GitHubClient github, GatewayService gatewayService,
                            @Value("${googol.github.files}") int files) {
        this.github = github;
        this.gatewayService = gatewayService;
        this.files = files;
    }

    @GetMapping("/auth/github/login")
    public String login(@RequestParam(name = "returnTo", defaultValue = "/") String returnTo,
                        HttpSession session, RedirectAttributes redirect) {
        if (!github.configured()) {
            redirect.addFlashAttribute("githubError", notConfigured());
            return "redirect:" + Pkce.safeReturnTo(returnTo);
        }
        OAuthSession.Started started = OAuthSession.start(session, PROVIDER, returnTo);
        return "redirect:" + github.authorizationUrl(OAuthSession.callbackUrl(PROVIDER),
                started.state(), started.codeChallenge());
    }

    @GetMapping("/auth/github/callback")
    public String callback(@RequestParam(name = "code", required = false) String code,
                           @RequestParam(name = "state", required = false) String state,
                           @RequestParam(name = "error", required = false) String error,
                           HttpServletRequest request, RedirectAttributes redirect) {
        HttpSession session = request.getSession();
        OAuthSession.Callback callback = OAuthSession.finish(session, PROVIDER, state);
        String returnTo = callback.returnTo();

        // Pedido de indexação feito antes do login (se houver); sai da sessão em qualquer caso
        Pending pending = (Pending) session.getAttribute(PENDING);
        session.removeAttribute(PENDING);

        if (!callback.valid()) {
            System.out.println("GitHub callback refused: state does not match this session");
            redirect.addFlashAttribute("githubError",
                    "Pedido de autorização inválido ou expirado. Tente iniciar sessão de novo.");
            return "redirect:" + returnTo;
        }
        if (error != null || code == null || code.isBlank()) {
            // ex.: error=access_denied quando o utilizador recusa no GitHub
            redirect.addFlashAttribute("githubError", "A autorização no GitHub foi cancelada.");
            return "redirect:" + returnTo;
        }
        try {
            String token = github.exchangeCode(code, callback.codeVerifier(), OAuthSession.callbackUrl(PROVIDER));
            request.changeSessionId(); // novo id de sessão depois do login (session fixation)
            session.setAttribute(TOKEN, token);
            System.out.println("GitHub login completed");
            if (pending != null && pending.back().equals(returnTo)) {
                // O utilizador tinha pedido a indexação: faz-se já, sem segundo clique
                return indexFiles(token, pending.query(), pending.back(), session, redirect);
            }
            redirect.addFlashAttribute("githubMessage", "Início de sessão no GitHub concluído: já pode indexar ficheiros.");
        } catch (GitHubException e) {
            System.out.println("GitHub login failed (" + e.getMessage() + ")");
            redirect.addFlashAttribute("githubError", "Não foi possível iniciar sessão: " + e.reason() + ".");
        }
        return "redirect:" + returnTo;
    }

    @PostMapping("/auth/github/logout")
    public String logout(@RequestParam(name = "returnTo", defaultValue = "/") String returnTo,
                         HttpSession session, RedirectAttributes redirect) {
        session.removeAttribute(TOKEN);
        redirect.addFlashAttribute("githubMessage", "Sessão do GitHub terminada.");
        return "redirect:" + Pkce.safeReturnTo(returnTo);
    }

    @PostMapping("/github/index")
    public String index(@RequestParam(name = "q", defaultValue = "") String query,
                        @RequestParam(name = "page", defaultValue = "1") String page,
                        HttpSession session, RedirectAttributes redirect) {
        query = query.trim();
        if (query.isEmpty()) {
            return "redirect:/";
        }
        String back = "/search?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
                + "&page=" + SearchController.parsePage(page);
        if (!github.configured()) {
            redirect.addFlashAttribute("githubError", notConfigured());
            return "redirect:" + back;
        }
        String token = (String) session.getAttribute(TOKEN);
        if (token == null) {
            // Sem sessão no GitHub: guarda o pedido e faz primeiro o login (o callback indexa e volta
            // a esta página de resultados)
            session.setAttribute(PENDING, new Pending(query, back));
            return "redirect:/auth/github/login?returnTo=" + URLEncoder.encode(back, StandardCharsets.UTF_8);
        }
        return indexFiles(token, query, back, session, redirect);
    }

    // Pesquisa no GitHub e pede à Gateway a indexação dos ficheiros; devolve o redirect para "back"
    private String indexFiles(String token, String query, String back, HttpSession session, RedirectAttributes redirect) {
        List<GitHubClient.CodeFile> found;
        try {
            found = github.searchCode(token, query, files);
        } catch (GitHubException e) {
            System.out.println("GitHub " + e.getMessage());
            if (e.tokenRejected()) {
                session.removeAttribute(TOKEN);
            }
            redirect.addFlashAttribute("githubError", "Não foi possível pesquisar no GitHub: " + e.reason() + ".");
            return "redirect:" + back;
        }
        if (found.isEmpty()) {
            redirect.addFlashAttribute("githubMessage", "O GitHub não encontrou ficheiros com estes termos.");
            return "redirect:" + back;
        }

        // Pede à Gateway a indexação de cada URL (o mesmo pedido da opção "indexar URL")
        List<IndexedFile> indexed = new ArrayList<>();
        int queued = 0;
        for (GitHubClient.CodeFile f : found) {
            try {
                GatewayInterface.IndexResult result = gatewayService.indexUrl(f.htmlUrl());
                boolean ok = result != GatewayInterface.IndexResult.INVALID;
                if (result == GatewayInterface.IndexResult.QUEUED || result == GatewayInterface.IndexResult.PENDING) {
                    queued++;
                }
                indexed.add(new IndexedFile(f.repository(), f.path(), f.htmlUrl(), SearchController.message(result), ok));
            } catch (GatewayUnavailableException | NoBarrelAvailableException e) {
                indexed.add(new IndexedFile(f.repository(), f.path(), f.htmlUrl(), e.getMessage(), false));
            }
        }
        System.out.println("GitHub: " + found.size() + " files found, " + queued + " sent for indexing");
        redirect.addFlashAttribute("githubFiles", indexed);
        redirect.addFlashAttribute("githubMessage", found.size() == 1
                ? "1 ficheiro do GitHub contém estes termos:"
                : found.size() + " ficheiros do GitHub contêm estes termos:");
        return "redirect:" + back;
    }

    private static String notConfigured() {
        return "A integração com o GitHub não está configurada neste servidor "
                + "(falta o client id e o client secret da OAuth App em chaves.properties).";
    }
}
