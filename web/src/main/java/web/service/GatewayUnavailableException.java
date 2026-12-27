package web.service;

/*
    A Gateway não respondeu em nenhuma das tentativas de um pedido.
    Os controladores apanham-na e mostram uma mensagem ao utilizador (sem stack trace).
*/
public class GatewayUnavailableException extends Exception {
    private static final long serialVersionUID = 1L;

    public GatewayUnavailableException(String message) {
        super(message);
    }
}
