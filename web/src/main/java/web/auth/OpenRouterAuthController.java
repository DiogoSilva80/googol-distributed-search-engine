package web.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import web.ai.AiException;
import web.ai.OpenRouterClient;
import web.ai.RecentSearches;

/*
    Login no OpenRouter por OAuth 2.0 com PKCE (o utilizador usa a sua própria conta e quota).

      GET  /auth/openrouter/login?returnTo=/search?q=...   gera code_verifier, code_challenge e state,
                                                          guarda-os na sessão e redireciona para o OpenRouter
      GET  /auth/openrouter/callback?code=...&state=...    confirma o state, troca o código pela chave
                                                          (com o code_verifier) e guarda a chave na sessão
      POST /auth/openrouter/logout                         retira a chave da sessão

    A chave fica SÓ na sessão do servidor: o browser só tem o cookie da sessão.
*/
@Controller
public class OpenRouterAuthController {

    // Atributo da sessão com a chave do utilizador (os valores temporários do OAuth ficam no OAuthSession)
    public static final String KEY = "openrouter.key";
    private static final String PROVIDER = "openrouter";

    private final OpenRouterClient openRouter;

    public OpenRouterAuthController(OpenRouterClient openRouter) {
        this.openRouter = openRouter;
    }

    @GetMapping("/auth/openrouter/login")
    public String login(@RequestParam(name = "returnTo", defaultValue = "/") String returnTo, HttpSession session) {
        OAuthSession.Started started = OAuthSession.start(session, PROVIDER, returnTo);
        return "redirect:" + openRouter.authorizationUrl(OAuthSession.callbackUrl(PROVIDER),
                started.codeChallenge(), started.state());
    }

    @GetMapping("/auth/openrouter/callback")
    public String callback(@RequestParam(name = "code", required = false) String code,
                           @RequestParam(name = "state", required = false) String state,
                           HttpServletRequest request, RedirectAttributes redirect) {
        HttpSession session = request.getSession();
        OAuthSession.Callback callback = OAuthSession.finish(session, PROVIDER, state);
        String returnTo = callback.returnTo();

        if (!callback.valid()) {
            System.out.println("OpenRouter callback refused: state does not match this session");
            redirect.addFlashAttribute("authError",
                    "Pedido de autorização inválido ou expirado. Tente iniciar sessão de novo.");
            return "redirect:" + returnTo;
        }
        if (code == null || code.isBlank()) {
            redirect.addFlashAttribute("authError", "A autorização no OpenRouter foi cancelada.");
            return "redirect:" + returnTo;
        }
        try {
            String key = openRouter.exchangeCode(code, callback.codeVerifier());
            // Novo identificador de sessão depois do login (evita "session fixation")
            request.changeSessionId();
            session.setAttribute(KEY, key);
            // As análises já guardadas foram geradas pela reserva: a próxima vez usa a IA principal
            RecentSearches.clearAnalyses(session);
            System.out.println("OpenRouter login completed");
            redirect.addFlashAttribute("authMessage", "Início de sessão no OpenRouter concluído: a análise usa a IA principal.");
        } catch (AiException e) {
            System.out.println("OpenRouter login failed (" + e.getMessage() + ")");
            redirect.addFlashAttribute("authError", "Não foi possível iniciar sessão: " + e.reason() + ".");
        }
        return "redirect:" + returnTo;
    }

    @PostMapping("/auth/openrouter/logout")
    public String logout(@RequestParam(name = "returnTo", defaultValue = "/") String returnTo,
                         HttpSession session, RedirectAttributes redirect) {
        session.removeAttribute(KEY);
        RecentSearches.clearAnalyses(session);
        redirect.addFlashAttribute("authMessage", "Sessão do OpenRouter terminada.");
        return "redirect:" + Pkce.safeReturnTo(returnTo);
    }
}
