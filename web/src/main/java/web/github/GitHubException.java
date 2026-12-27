package web.github;

/*
    Falha de um pedido ao GitHub.
    - reason: motivo para mostrar ao utilizador (português, sem detalhes técnicos)
    - getMessage(): detalhe para o log
    - tokenRejected: o token já não é válido (expirou ou foi revogado): sai da sessão
*/
public class GitHubException extends Exception {

    private final String reason;
    private final boolean tokenRejected;

    public GitHubException(String logDetail, String reason, boolean tokenRejected) {
        super(logDetail);
        this.reason = reason;
        this.tokenRejected = tokenRejected;
    }

    public String reason() {
        return reason;
    }

    public boolean tokenRejected() {
        return tokenRejected;
    }
}
