package web.ai;

import common.SearchResult;
import jakarta.servlet.http.HttpSession;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/*
    Últimas pesquisas de cada utilizador, guardadas na sua sessão HTTP.

    A página de resultados abre logo e a análise por IA é pedida a seguir por AJAX (GET /api/analysis),
    porque a IA pode demorar vários segundos. Esse segundo pedido não volta a pesquisar na Gateway
    (contaria duas vezes no top 10): usa os resultados guardados aqui. A análise também fica guardada,
    para recarregar a página não gastar outro pedido à IA (os modelos gratuitos têm limite diário).

    Guarda no máximo MAX pesquisas por sessão (as mais antigas saem). Os acessos são sincronizados:
    o mesmo utilizador pode ter vários separadores a fazer pedidos ao mesmo tempo.
*/
public class RecentSearches implements Serializable {

    private static final String ATTRIBUTE = "googol.recentSearches";
    private static final int MAX = 10;

    // Resultados de uma pesquisa e, depois de gerada com sucesso, a sua análise
    public static class Search implements Serializable {
        private final List<SearchResult> results;
        private AnalysisService.Analysis analysis;

        Search(List<SearchResult> results) {
            this.results = List.copyOf(results);
        }

        public List<SearchResult> results() {
            return results;
        }

        public synchronized AnalysisService.Analysis analysis() {
            return analysis;
        }

        public synchronized void setAnalysis(AnalysisService.Analysis analysis) {
            this.analysis = analysis;
        }
    }

    // Ordem de inserção; ao passar de MAX, sai a mais antiga
    private final LinkedHashMap<String, Search> entries = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Search> eldest) {
            return size() > MAX;
        }
    };

    // Objeto da sessão (criado na primeira pesquisa)
    public static RecentSearches of(HttpSession session) {
        synchronized (session) {
            RecentSearches r = (RecentSearches) session.getAttribute(ATTRIBUTE);
            if (r == null) {
                r = new RecentSearches();
                session.setAttribute(ATTRIBUTE, r);
            }
            return r;
        }
    }

    public synchronized void put(String query, int page, List<SearchResult> results) {
        String key = key(query, page);
        if (!entries.containsKey(key)) { // a mesma pesquisa outra vez mantém a análise já gerada
            entries.put(key, new Search(results));
        }
    }

    // null se a pesquisa não foi feita nesta sessão (ou já saiu da lista)
    public synchronized Search get(String query, int page) {
        return entries.get(key(query, page));
    }

    // Apaga as análises guardadas (os resultados ficam). Chamado ao iniciar ou terminar sessão no
    // OpenRouter: a análise antiga foi gerada por outra IA (ex.: a de reserva, antes do login).
    public synchronized void clearAnalyses() {
        entries.values().forEach(s -> s.setAnalysis(null));
    }

    // Igual, mas só se a sessão já tiver pesquisas (não cria o objeto)
    public static void clearAnalyses(HttpSession session) {
        RecentSearches r;
        synchronized (session) {
            r = (RecentSearches) session.getAttribute(ATTRIBUTE);
        }
        if (r != null) {
            r.clearAnalyses();
        }
    }

    private static String key(String query, int page) {
        return page + "\n" + query;
    }
}
