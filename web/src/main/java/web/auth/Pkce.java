package web.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/*
    Valores aleatórios do OAuth 2.0 (RFC 7636, PKCE, e o parâmetro "state").

    - code_verifier: segredo aleatório que fica SÓ na sessão do servidor.
    - code_challenge = BASE64URL(SHA-256(code_verifier)), sem "=" no fim: vai no redirect para o
      fornecedor. Na troca do código o servidor envia o code_verifier e o fornecedor confirma que o
      hash coincide. Quem intercetar o código (ex.: no histórico do browser) não o consegue trocar
      sem o verifier.
    - state: valor aleatório guardado na sessão e devolvido pelo fornecedor no regresso; se não
      coincidir, o pedido não foi iniciado por este utilizador (proteção contra CSRF) e é recusado.
*/
public final class Pkce {

    private static final SecureRandom random = new SecureRandom();

    private Pkce() {
    }

    // Texto aleatório seguro para URLs (base64url de "bytes" bytes aleatórios)
    public static String randomToken(int bytes) {
        byte[] b = new byte[bytes];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    // 32 bytes -> 43 caracteres (o RFC 7636 pede entre 43 e 128)
    public static String newVerifier() {
        return randomToken(32);
    }

    // Método S256: BASE64URL(SHA-256(verifier))
    public static String challenge(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e); // todas as JVM têm SHA-256
        }
    }

    // Endereço local para onde voltar depois do login. Só aceita caminhos deste servidor ("/..."),
    // para o parâmetro não poder ser usado para redirecionar para outro site (open redirect).
    public static String safeReturnTo(String returnTo) {
        if (returnTo == null || !returnTo.startsWith("/") || returnTo.startsWith("//") || returnTo.contains("\\")) {
            return "/";
        }
        return returnTo;
    }
}
