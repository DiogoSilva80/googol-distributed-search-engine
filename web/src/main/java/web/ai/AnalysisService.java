package web.ai;

import common.SearchResult;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.Serializable;
import java.util.List;

/*
    Análise contextualizada de uma pesquisa, gerada por IA a partir dos termos e das citações curtas
    dos resultados (o que o enunciado pede).

    Ordem: 1) OpenRouter, com a chave do utilizador (se tiver iniciado sessão);
           2) se falhar (ou sem sessão), Gemini, a IA de reserva, com a chave do servidor;
           3) se as duas falharem, a página mostra que a análise não está disponível (sem exceção).
    Cada falha deixa uma linha no log (sem stack trace).
*/
@Service
public class AnalysisService {

    // Resultado para a página: texto, quem o gerou e, se foi a reserva, porquê
    // (Serializable: fica guardado na sessão HTTP, em RecentSearches)
    public record Analysis(boolean ok, String text, String provider, String model, boolean fallback, String notice)
            implements Serializable {
    }

    // keyRejected: a chave do OpenRouter foi recusada e deve sair da sessão
    public record Outcome(Analysis analysis, boolean keyRejected) {
    }

    static final String SYSTEM_PROMPT = """
            És o assistente do Googol, um motor de pesquisa. Recebes os termos de uma pesquisa e os \
            primeiros resultados (título, URL e uma citação curta de cada página). Escreve em português \
            de Portugal uma análise contextualizada, com 3 a 5 frases e sem listas: o que o utilizador \
            provavelmente procura, de que tratam os resultados e o que têm em comum. Baseia-te nas \
            citações; não inventes factos sobre páginas que não estejam nos resultados. Não uses Markdown.""";

    private final OpenRouterClient openRouter;
    private final GeminiClient gemini;
    private final int maxResults;

    public AnalysisService(OpenRouterClient openRouter, GeminiClient gemini,
                           @Value("${googol.ai.max-results}") int maxResults) {
        this.openRouter = openRouter;
        this.gemini = gemini;
        this.maxResults = maxResults;
    }

    public Outcome analyze(String query, List<SearchResult> results, String openRouterKey) {
        String prompt = prompt(query, results);
        String notice;
        boolean keyRejected = false;

        // 1) OpenRouter (IA principal)
        if (openRouterKey == null) {
            notice = "não iniciou sessão no OpenRouter";
        } else {
            try {
                OpenRouterClient.Reply reply = openRouter.chat(openRouterKey, SYSTEM_PROMPT, prompt);
                return new Outcome(new Analysis(true, reply.text(), "OpenRouter", reply.model(), false, null), false);
            } catch (AiException e) {
                System.out.println("OpenRouter analysis failed (" + e.getMessage() + "); trying the fallback AI");
                notice = e.reason();
                keyRejected = e.keyRejected();
            }
        }

        // 2) Gemini (IA de reserva)
        try {
            String text = gemini.generate(SYSTEM_PROMPT, prompt);
            return new Outcome(new Analysis(true, text, "Gemini", gemini.model(), true, notice), keyRejected);
        } catch (AiException e) {
            System.out.println("Fallback AI analysis failed (" + e.getMessage() + ")");
            String text = "A análise por IA não está disponível de momento: " + notice + " e " + e.reason() + ".";
            return new Outcome(new Analysis(false, text, null, null, true, notice), keyRejected);
        }
    }

    // Mensagem do utilizador para o modelo: termos e os primeiros resultados (título, URL, citação)
    String prompt(String query, List<SearchResult> results) {
        StringBuilder sb = new StringBuilder("Pesquisa: ").append(query).append("\n\nResultados:\n");
        int n = Math.min(maxResults, results.size());
        for (int i = 0; i < n; i++) {
            SearchResult r = results.get(i);
            sb.append(i + 1).append(". ").append(clip(r.getTitle(), 150)).append(" (").append(r.getUrl()).append(")\n")
                    .append("   ").append(clip(r.getSnippet(), 300)).append('\n');
        }
        return sb.toString();
    }

    private static String clip(String s, int max) {
        if (s == null || s.isBlank()) {
            return "(sem texto)";
        }
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }
}
