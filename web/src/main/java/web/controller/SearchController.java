package web.controller;

import barrel.BarrelInterface;
import common.SearchResult;
import gateway.GatewayInterface;
import gateway.NoBarrelAvailableException;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import web.ai.RecentSearches;
import web.auth.OpenRouterAuthController;
import web.github.GitHubClient;
import web.github.GitHubController;
import web.service.GatewayService;
import web.service.GatewayUnavailableException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/*
    Controller do MVC: recebe os pedidos HTTP do browser, pede os dados ao Model (GatewayService,
    que fala com a Gateway por RMI) e escolhe a View (template Thymeleaf em resources/templates).
    O controlador não gera HTML: só preenche o Model com os dados que a template mostra.

    Rotas:
      GET  /                        página inicial (pesquisar, indexar URL, ligações para uma página)
      GET  /search?q=...&page=N     resultados da pesquisa, de 10 em 10 (N começa em 1)
      POST /index  (url)            pede a indexação de um URL; responde com redirect (padrão
                                    Post/Redirect/Get: recarregar a página não repete o pedido)
      GET  /backlinks?url=...       páginas com ligação para um URL

    A página de resultados tem também a análise por IA: os resultados ficam na sessão (RecentSearches)
    e o browser pede a análise depois, por AJAX (AnalysisController), para a página não esperar pela IA.
    E o painel do GitHub, para indexar 5 ficheiros que contenham os termos (GitHubController).

    Falhas da Gateway (indisponível, sem Barrels) aparecem como mensagens na própria página.
*/
@Controller
public class SearchController {

    // Resultados por página (o mesmo valor que os Barrels usam)
    static final int PAGE_SIZE = BarrelInterface.PAGE_SIZE;

    private final GatewayService gatewayService;
    private final GitHubClient github;

    // Injeção de dependências pelo construtor (o Spring passa os beans)
    public SearchController(GatewayService gatewayService, GitHubClient github) {
        this.gatewayService = gatewayService;
        this.github = github;
    }

    @GetMapping("/")
    public String home() {
        return "index";
    }

    @GetMapping("/search")
    public String search(@RequestParam(name = "q", defaultValue = "") String query,
                         @RequestParam(name = "page", defaultValue = "1") String pageParam,
                         HttpSession session, Model model) {
        query = query.trim();
        if (query.isEmpty()) {
            return "redirect:/";
        }
        int page = parsePage(pageParam);
        model.addAttribute("query", query);
        model.addAttribute("page", page);
        try {
            // Na Gateway as páginas começam em 0
            List<SearchResult> results = gatewayService.search(query, page - 1);
            model.addAttribute("results", results);
            // Número do primeiro resultado desta página (11 na segunda página, ...)
            model.addAttribute("first", (page - 1) * PAGE_SIZE + 1);
            // Uma página incompleta é a última; uma página cheia pode ser seguida de outra
            model.addAttribute("hasNext", results.size() == PAGE_SIZE);
            // Para voltar a esta página depois dos logins (OpenRouter e GitHub)
            model.addAttribute("returnTo", "/search?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
                    + "&page=" + page);
            // Análise por IA (só há o que analisar se houver resultados)
            if (!results.isEmpty()) {
                RecentSearches.of(session).put(query, page, results);
                model.addAttribute("openRouterLoggedIn", session.getAttribute(OpenRouterAuthController.KEY) != null);
            }
            // GitHub: indexar ficheiros com os mesmos termos (mesmo sem resultados no Googol)
            model.addAttribute("githubConfigured", github.configured());
            model.addAttribute("githubLoggedIn", session.getAttribute(GitHubController.TOKEN) != null);
        } catch (GatewayUnavailableException | NoBarrelAvailableException e) {
            model.addAttribute("error", e.getMessage());
        }
        return "search";
    }

    @PostMapping("/index")
    public String indexUrl(@RequestParam(name = "url", defaultValue = "") String url,
                           RedirectAttributes redirect) {
        url = url.trim();
        if (url.isEmpty()) {
            redirect.addFlashAttribute("error", "Indique o URL a indexar.");
            return "redirect:/";
        }
        try {
            GatewayInterface.IndexResult result = gatewayService.indexUrl(url);
            // Atributos "flash": sobrevivem ao redirect (ficam na sessão até ao pedido seguinte)
            if (result == GatewayInterface.IndexResult.INVALID) {
                redirect.addFlashAttribute("error", message(result));
            } else {
                redirect.addFlashAttribute("message", message(result));
            }
        } catch (GatewayUnavailableException | NoBarrelAvailableException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        redirect.addFlashAttribute("indexedUrl", url);
        return "redirect:/";
    }

    @GetMapping("/backlinks")
    public String backlinks(@RequestParam(name = "url", defaultValue = "") String url,
                            @RequestParam(name = "q", required = false) String query,
                            @RequestParam(name = "page", required = false) String page,
                            Model model) {
        url = url.trim();
        if (url.isEmpty()) {
            return "redirect:/";
        }
        model.addAttribute("url", url);
        // Para o botão "voltar aos resultados" (quando se chega aqui a partir de uma pesquisa)
        model.addAttribute("query", query);
        model.addAttribute("page", page == null ? null : parsePage(page));
        try {
            model.addAttribute("links", gatewayService.getBacklinks(url));
        } catch (GatewayUnavailableException | NoBarrelAvailableException e) {
            model.addAttribute("error", e.getMessage());
        }
        return "backlinks";
    }

    // Número da página pedida (1 se faltar ou não for um número positivo)
    public static int parsePage(String value) {
        try {
            return Math.max(1, Integer.parseInt(value.trim()));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    // Mensagem para o utilizador (as mesmas do cliente de consola)
    public static String message(GatewayInterface.IndexResult result) {
        return switch (result) {
            case QUEUED -> "URL colocado no início da fila: vai ser indexado assim que possível.";
            case ALREADY_KNOWN -> "Este URL já foi (ou está a ser) indexado.";
            case INVALID -> "URL inválido: tem de começar por http:// ou https://.";
            case PENDING -> "A fila de URLs está indisponível: a Gateway guardou o pedido e envia-o assim que a fila voltar.";
        };
    }
}
