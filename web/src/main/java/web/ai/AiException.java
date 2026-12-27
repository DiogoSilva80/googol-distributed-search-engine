package web.ai;

/*
    Falha de um fornecedor de IA.
    - reason: motivo para mostrar ao utilizador (português, sem detalhes técnicos)
    - getMessage(): detalhe para o log (código HTTP e mensagem do fornecedor)
    - keyRejected: a chave do utilizador foi recusada (expirou ou foi revogada): sai da sessão
*/
public class AiException extends Exception {

    private final String reason;
    private final boolean keyRejected;

    public AiException(String logDetail, String reason, boolean keyRejected) {
        super(logDetail);
        this.reason = reason;
        this.keyRejected = keyRejected;
    }

    public String reason() {
        return reason;
    }

    public boolean keyRejected() {
        return keyRejected;
    }
}
