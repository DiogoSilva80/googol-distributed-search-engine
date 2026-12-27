package web.auth;

import jakarta.servlet.http.HttpSession;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/*
    Parte comum dos dois logins OAuth 2.0 (OpenRouter e GitHub): os valores temporários do pedido
    de autorização ficam na sessão HTTP do utilizador, com o nome do fornecedor como prefixo.

    start():  gera o code_verifier (PKCE) e o state, guarda-os na sessão com o endereço de regresso
    finish(): no callback, confirma o state e devolve o verifier. Os valores são de uso único: saem
              da sessão logo no primeiro callback, certo ou errado.
*/
public final class OAuthSession {

    // Devolvido por start(): o que vai no URL de autorização
    public record Started(String state, String codeChallenge) {
    }

    // Devolvido por finish(): valid = o state coincide com o guardado nesta sessão
    public record Callback(boolean valid, String codeVerifier, String returnTo) {
    }

    private OAuthSession() {
    }

    public static Started start(HttpSession session, String provider, String returnTo) {
        String verifier = Pkce.newVerifier();
        String state = Pkce.randomToken(16);
        session.setAttribute(provider + ".verifier", verifier);
        session.setAttribute(provider + ".state", state);
        session.setAttribute(provider + ".returnTo", Pkce.safeReturnTo(returnTo));
        return new Started(state, Pkce.challenge(verifier));
    }

    public static Callback finish(HttpSession session, String provider, String state) {
        String expected = (String) session.getAttribute(provider + ".state");
        String verifier = (String) session.getAttribute(provider + ".verifier");
        String returnTo = Pkce.safeReturnTo((String) session.getAttribute(provider + ".returnTo"));
        session.removeAttribute(provider + ".state");
        session.removeAttribute(provider + ".verifier");
        session.removeAttribute(provider + ".returnTo");
        boolean valid = expected != null && verifier != null && expected.equals(state);
        return new Callback(valid, verifier, returnTo);
    }

    // Endereço de regresso (callback) calculado a partir do pedido atual: mesmo esquema, máquina e
    // porta (funciona em http://localhost:8080 e, no passo 6, em https)
    public static String callbackUrl(String provider) {
        return ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/auth/" + provider + "/callback").toUriString();
    }
}
