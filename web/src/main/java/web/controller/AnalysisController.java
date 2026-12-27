package web.controller;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import web.ai.AnalysisService;
import web.ai.RecentSearches;
import web.auth.OpenRouterAuthController;

/*
    Pedido AJAX da página de resultados: GET /api/analysis?q=...&page=N -> JSON com a análise por IA.
    @RestController: o valor devolvido é convertido em JSON (não há template).

    Usa os resultados que a página de resultados guardou na sessão (RecentSearches), por isso não
    pesquisa outra vez na Gateway. A análise gerada fica guardada: recarregar não chama a IA de novo.
*/
@RestController
public class AnalysisController {

    private final AnalysisService analysisService;

    public AnalysisController(AnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    @GetMapping("/api/analysis")
    public ResponseEntity<AnalysisService.Analysis> analysis(@RequestParam(name = "q", defaultValue = "") String query,
                                                             @RequestParam(name = "page", defaultValue = "1") String page,
                                                             HttpSession session) {
        RecentSearches.Search entry = RecentSearches.of(session).get(query.trim(), SearchController.parsePage(page));
        if (entry == null || entry.results().isEmpty()) {
            return ResponseEntity.status(404).body(new AnalysisService.Analysis(false,
                    "Faça a pesquisa de novo para obter a análise.", null, null, false, null));
        }
        AnalysisService.Analysis cached = entry.analysis();
        if (cached != null) {
            return ResponseEntity.ok(cached);
        }
        String key = (String) session.getAttribute(OpenRouterAuthController.KEY);
        AnalysisService.Outcome outcome = analysisService.analyze(query.trim(), entry.results(), key);
        if (outcome.keyRejected()) {
            // Chave expirada ou revogada: o utilizador tem de iniciar sessão outra vez
            session.removeAttribute(OpenRouterAuthController.KEY);
        }
        if (outcome.analysis().ok()) {
            entry.setAnalysis(outcome.analysis());
        }
        return ResponseEntity.ok(outcome.analysis());
    }
}
