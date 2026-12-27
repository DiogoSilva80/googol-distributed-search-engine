// Análise por IA na página de resultados, pedida por AJAX depois de a página abrir (a IA pode demorar
// vários segundos e os resultados não devem ficar à espera dela).
// O texto vem de um modelo de IA: entra com textContent, nunca com innerHTML (sem XSS).
(function () {
    "use strict";

    const panel = document.getElementById("ai");
    if (!panel) {
        return;
    }
    const text = document.getElementById("ai-text");
    const source = document.getElementById("ai-source");

    const url = "/api/analysis?q=" + encodeURIComponent(panel.dataset.query)
        + "&page=" + encodeURIComponent(panel.dataset.page);

    function show(analysis) {
        text.textContent = analysis.text;
        text.classList.toggle("unavailable", !analysis.ok);
        if (!analysis.ok) {
            source.textContent = "";
        } else if (!analysis.fallback) {
            source.textContent = "Gerado pela IA principal: OpenRouter (" + analysis.model + ").";
        } else {
            source.textContent = "Gerado pela IA de reserva: Gemini (" + analysis.model + "), porque "
                + analysis.notice + ".";
        }
    }

    fetch(url, { headers: { "Accept": "application/json" } })
        .then(function (response) {
            return response.json();
        })
        .then(show)
        .catch(function () {
            show({ ok: false, text: "Não foi possível obter a análise por IA (o servidor não respondeu)." });
        });
})();
