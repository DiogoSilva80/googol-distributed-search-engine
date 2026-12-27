package web.controller;

import org.springframework.http.HttpStatus;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;

/*
    Erros inesperados nos controladores (por exemplo, uma RuntimeException vinda da Gateway por RMI):
    em vez da página de erro com detalhes técnicos, o utilizador vê uma página simples (error.html)
    e o servidor regista uma linha no log, sem stack trace.
    Os erros HTTP normais (404, pedido inválido) usam a mesma template error.html (mecanismo do Spring Boot).
*/
@ControllerAdvice
public class ErrorHandling {

    @ExceptionHandler(RuntimeException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public String unexpected(RuntimeException e, Model model) {
        System.out.println("Unexpected error while handling a request: " + e);
        model.addAttribute("status", 500);
        return "error";
    }
}
