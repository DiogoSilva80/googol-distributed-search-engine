package web.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/*
    Página das estatísticas. O controlador só devolve a página: os dados chegam depois, pelo
    WebSocket /ws/stats (StatsEndpoint), sempre que mudam.
*/
@Controller
public class StatsController {

    @GetMapping("/stats")
    public String stats() {
        return "stats";
    }
}
