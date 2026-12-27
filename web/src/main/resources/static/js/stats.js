// Cliente WebSocket da página /stats (slides t15: new WebSocket, onopen, onmessage, onclose).
// O servidor envia uma mensagem JSON sempre que as estatísticas mudam; a página só as mostra.
// Os textos vindos do servidor (ex.: termos pesquisados) entram com textContent, nunca com
// innerHTML, por isso não são interpretados como HTML (sem XSS).
(function () {
    "use strict";

    const status = document.getElementById("status");
    const topList = document.getElementById("top-searches");
    const topEmpty = document.getElementById("top-empty");
    const barrelsBody = document.getElementById("barrels");
    const barrelsEmpty = document.getElementById("barrels-empty");

    // ws:// com HTTP e wss:// com HTTPS (o mesmo servidor e porta da página)
    const url = (location.protocol === "https:" ? "wss://" : "ws://") + location.host + "/ws/stats";

    // Espera antes de voltar a ligar, se a ligação ao servidor web cair (cresce até 10 s)
    let retryMs = 1000;

    function setStatus(text, kind) {
        status.textContent = text;
        status.className = "notice" + (kind ? " " + kind : "");
    }

    function time() {
        return new Date().toLocaleTimeString("pt-PT");
    }

    // Décimas de segundo com 2 casas decimais, à portuguesa (ex.: 1,25)
    function tenths(value) {
        return value.toLocaleString("pt-PT", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
    }

    function cell(row, text, numeric) {
        const td = document.createElement("td");
        td.textContent = text;
        if (numeric) {
            td.className = "num";
        }
        row.appendChild(td);
    }

    function render(stats) {
        // Top 10 pesquisas
        topList.replaceChildren();
        for (const s of stats.topSearches) {
            const li = document.createElement("li");
            const query = document.createElement("span");
            query.textContent = s.query;
            const count = document.createElement("span");
            count.className = "count";
            count.textContent = s.count === 1 ? "1 vez" : s.count + " vezes";
            li.append(query, " ", count);
            topList.appendChild(li);
        }
        topEmpty.hidden = stats.topSearches.length > 0;

        // Barrels ativos
        barrelsBody.replaceChildren();
        for (const b of stats.barrels) {
            const tr = document.createElement("tr");
            cell(tr, b.name, false);
            cell(tr, b.pages.toLocaleString("pt-PT"), true);
            cell(tr, b.words.toLocaleString("pt-PT"), true);
            cell(tr, b.searches.toLocaleString("pt-PT"), true);
            cell(tr, b.searches > 0 ? tenths(b.avgResponseTenths) : "—", true);
            barrelsBody.appendChild(tr);
        }
        barrelsEmpty.hidden = stats.barrels.length > 0;

        if (stats.gatewayAvailable) {
            setStatus("Atualizado às " + time() + " (as estatísticas chegam sempre que mudam).", "ok");
        } else {
            setStatus("A Gateway não está disponível: os valores podem estar desatualizados. "
                + "A página atualiza-se sozinha quando ela voltar.", "error");
        }
    }

    function connect() {
        const socket = new WebSocket(url);

        socket.onopen = function () {
            retryMs = 1000;
            setStatus("Ligado. À espera das estatísticas...", "");
        };

        socket.onmessage = function (event) {
            render(JSON.parse(event.data));
        };

        // Ligação ao servidor web perdida (ex.: servidor reiniciado): volta a ligar sozinho
        socket.onclose = function () {
            setStatus("Ligação ao servidor web perdida. Nova tentativa dentro de "
                + Math.round(retryMs / 1000) + " s...", "error");
            setTimeout(connect, retryMs);
            retryMs = Math.min(retryMs * 2, 10000);
        };
    }

    connect();
})();
