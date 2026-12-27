# Projeto de Sistemas Distribuídos 2026/2027

## Meta 2 - Googol: interface web, WebSockets e serviços REST

11 de Dezembro de 2026

**Membros do Grupo**

- Filipe da Cruz Simões – n.º 2024200991, PL7, uc2024200991@student.uc.pt
- Diogo António Mesquita Ferrão da Silva – n.º 2024199827, PL7, uc2024199827@student.uc.pt

---

## 1. Arquitetura de software

A meta 2 acrescenta ao Googol da meta 1 um **servidor web em Spring Boot com Thymeleaf** (pasta `web`). O servidor web é mais um cliente RMI da Gateway, tal como o `Client` de consola: os Barrels, a fila, os Downloaders e a Gateway não mudaram. O Maven (wrapper `mvnw`) compila as fontes da meta 1 juntamente com as do servidor web, por isso as interfaces RMI são as mesmas.

```mermaid
flowchart LR
    B[Browser] -->|"HTTP(S): páginas e AJAX"| W
    B <-->|"WebSocket /ws/stats"| W
    W[Servidor web<br/>Spring Boot] -->|"RMI: pesquisa, indexar, ligações, ping"| G[Gateway]
    G -->|"RMI callback: statsUpdated"| W
    G -->|RMI| BA[Barrels]
    G -->|RMI| Q[URLQueue]
    W -->|"REST + OAuth 2.0"| OR[OpenRouter]
    W -->|REST| GE[Gemini]
    W -->|"REST + OAuth 2.0"| GH[GitHub]
```

*Figura 1: O servidor web entre o browser, a Gateway (RMI) e os serviços REST externos.*

**Organização do código.** O servidor web está no pacote `web`, dividido por responsabilidade: `controller` (pedidos HTTP), `service` (ligação RMI à Gateway e estatísticas), `websocket` (endpoint), `ai`, `auth` e `github` (serviços externos e OAuth), `rest` (cliente HTTP comum) e `config`; as views estão em `resources/templates` e o CSS/JS em `resources/static`.

**MVC.** Os pedidos HTTP chegam aos *controllers*, que usam os serviços (o *model*) e devolvem o nome de uma *view* Thymeleaf:

| Camada | Classes / ficheiros |
|---|---|
| Controllers | `SearchController` (`/`, `/search`, `POST /index`, `/backlinks`), `StatsController` (`/stats`), `AnalysisController` (`/api/analysis`, JSON), `OpenRouterAuthController`, `GitHubController`, `ErrorHandling` |
| Model (serviços) | `GatewayService` (RMI), `StatsService` (callback RMI), `AnalysisService`, `OpenRouterClient`, `GeminiClient`, `GitHubClient`, `HttpJson` (REST), `OAuthSession`, `Pkce`, `RecentSearches` |
| Views | `index`, `search`, `backlinks`, `stats`, `error` e `fragments` (cabeçalho comum); `stats.js` e `analysis.js` |

Os formulários usam *Post/Redirect/Get*: depois de um `POST` o servidor redireciona, com o resultado numa mensagem *flash*, e recarregar a página não repete o pedido. Todo o texto vindo da Gateway é escapado pelo Thymeleaf (sem XSS). A sessão HTTP é identificada só por cookie e guarda os tokens OAuth, que nunca chegam ao browser.

**Processos, threads e sockets.** Cada componente é um processo (Gateway, Barrels, fila, Downloaders, servidor web). No servidor web: as threads do Tomcat atendem os pedidos HTTP e as ligações WebSocket; as threads do RMI recebem os callbacks da Gateway; o `StatsService` tem uma thread que envia as estatísticas aos browsers e outra que verifica a Gateway periodicamente. Sockets: HTTP/HTTPS e WebSocket na mesma porta (8080 ou 8443), RMI (TCP) nos dois sentidos com a Gateway, e HTTPS para os serviços REST.

## 2. Integração do Spring Boot com o servidor RMI

Antes de arrancar o Spring, `GoogolWebApplication.main` lê o `googol.properties` da meta 1 e prepara o RMI (IP anunciado e tempos limite). A configuração passa a ser um *bean*. O `GatewayService` (`@Service`, um único objeto partilhado por todos os pedidos) obtém a referência remota no registry da Gateway e repete o pedido se ela falhar: troca logo uma referência antiga (Gateway reiniciada) e, noutras falhas, tenta até 3 vezes com 1 s de intervalo. Se a Gateway continuar em baixo, a página mostra uma mensagem de erro, sem exceções. Como o bean é usado por várias threads ao mesmo tempo, a referência está protegida (`volatile` e `synchronized`).

## 3. WebSockets e a sua integração com o RMI

A página `/stats` abre um WebSocket (`ws://`, ou `wss://` em HTTPS) para `@ServerEndpoint("/ws/stats")`. O caminho das estatísticas é:

1. O `StatsService` exporta um objeto remoto `StatsListener` e subscreve-se **uma vez** na Gateway (`subscribeStats`), por muitos browsers que estejam abertos.
2. Quando o top 10, os tamanhos dos índices ou os tempos médios mudam, a Gateway chama `statsUpdated` (callback RMI).
3. Uma thread própria converte as estatísticas em JSON e o `StatsEndpoint` envia-as a todas as sessões abertas (sob um lock, porque cada sessão só aceita um envio de cada vez). Um browser lento não atrasa a Gateway.
4. O `stats.js` atualiza a página com `textContent`. Não há refrescamento periódico: só chega uma mensagem quando algo muda. A última mensagem é enviada a quem se liga (`@OnOpen`).

Para detetar falhas, o servidor web faz `ping()` à Gateway a cada 3 s: se ela cair, os browsers recebem um aviso e mantêm os últimos valores; quando volta (mesmo reiniciada), o servidor web subscreve-se de novo. Se o próprio servidor web reiniciar, o browser volta a ligar-se sozinho.

## 4. Integração com os serviços REST e OAuth 2.0

Todos os pedidos REST são feitos à mão com `java.net.http.HttpClient` e JSON (`HttpJson`), sem bibliotecas que escondam o REST ou o OAuth. Os segredos ficam em `web/chaves.properties`, fora do repositório.

**Análise por IA.** A página de resultados abre logo e pede a análise por AJAX (`/api/analysis`), que usa os resultados guardados na sessão (não volta a pesquisar). O texto é gerado a partir dos termos e das citações dos 5 primeiros resultados:

- **IA principal, OpenRouter** (`POST /api/v1/chat/completions`). Cada utilizador entra com a sua conta por **OAuth 2.0 com PKCE**: o servidor gera `code_verifier` e `state`, redireciona para `openrouter.ai/auth` com `code_challenge` (S256), confirma o `state` no regresso e troca o código pela chave do utilizador (`POST /api/v1/auth/keys` com o `code_verifier`). A chave fica só na sessão. O pedido leva uma lista de modelos gratuitos de reserva (`models`).
- **IA de reserva, Gemini** (`generateContent`), só usada se o OpenRouter falhar (sem sessão, limite diário, erro ou tempo limite). A página indica quem gerou o texto e, sendo a reserva, porquê.

**GitHub.** Depois de uma pesquisa, o botão "Indexar 5 ficheiros do GitHub" usa **OAuth 2.0** (código de autorização com *client secret*, `state` e PKCE): sem sessão, o pedido fica guardado e o login é feito primeiro. O código é trocado pelo token (`POST /login/oauth/access_token`); depois, `GET /search/code?q=<termos>&per_page=5` (com `Authorization: Bearer` e `X-GitHub-Api-Version: 2026-03-10`) e cada `html_url` é enviado à Gateway para indexação, como um URL introduzido pelo utilizador.

**Extras.** HTTPS com certificado autoassinado (perfil `https`, porta 8443, cookie `Secure`); páginas adaptadas a ecrãs de smartphone.

## 5. Testes

Os testes são de três tipos: **JUnit** (56 testes; servidor web inteiro, com a Gateway, o OpenRouter, o Gemini e o GitHub simulados por servidores locais), os testes da meta 1 (`UnitTests` e `SystemTest`, 38 verificações com processos reais) e o **`WebSystemTest`** (35 verificações): o sistema completo em processos reais (Gateway, dois Barrels, fila, Downloader e servidor web), testado pela interface web, com avarias provocadas. Houve ainda ensaios manuais com as contas reais de OpenRouter, Gemini e GitHub, por HTTP e HTTPS. Todos os resultados vêm de execuções reais (11 de dezembro); os testes instáveis foram repetidos 20 vezes.

*Tabela 1: Testes agrupados (J = JUnit, U = unitários da meta 1, S = sistema, R = ensaio real).*

| Descrição | Resultado |
|---|:---:|
| Indexar URL do utilizador (válido, inválido, repetido) e indexação iterativa (J, S) | **PASS** |
| Pesquisa AND, ordem por ligações recebidas, 10 em 10, páginas com ligação (J, S) | **PASS** |
| Gateway em baixo, reiniciada ou sem Barrels: mensagem clara e recuperação sozinha (J, S) | **PASS** |
| Barrel morto: pesquisas continuam; estatísticas mostram a saída e o regresso (S) | **PASS** |
| WebSocket: estado ao abrir, nada sem alterações, envio a todos quando muda (J, S) | **PASS** |
| WebSocket: Gateway em baixo e reiniciada; servidor web reiniciado (J, S) | **PASS** |
| OpenRouter OAuth PKCE: `state` e `code_verifier` errados recusados, chave fora do browser (J, R) | **PASS** |
| IA: análise com termos e citações; reserva por falta de sessão, 429, tempo limite, chave recusada (J, S, R) | **PASS** |
| GitHub OAuth: secret e verifier, `state` errado, autorização recusada, token expirado (J, R) | **PASS** |
| GitHub `/search/code`: 5 ficheiros indexados com um clique, limite 403, sem resultados (J, S, R) | **PASS** |
| HTTPS: TLS, cookie `Secure`, `wss://`, callbacks OAuth `https://` (J, R) | **PASS** |
| Smartphone: todas as páginas a 360 e 390 px sem conteúdo fora do ecrã (R) | **PASS** |
| Sem XSS: termos e textos mostrados como texto (J, R) | **PASS** |
| Testes da meta 1 sem regressões (U, S) | **PASS** |
| Logs de todos os processos sem exceções inesperadas (S) | **PASS** |
| Sistema distribuído por dois computadores: indexar, pesquisar, estatísticas, IA, GitHub, avarias de Barrel e Gateway (R) | **PASS** |

## 6. Distribuição de tarefas

| Membro | Tarefas |
|---|---|
| Filipe | Integração RMI (`GatewayService`), MVC e views Thymeleaf, WebSockets (`StatsService`, `StatsEndpoint`, `stats.js`), extras HTTPS e smartphone |
| Diogo | Preparação do projeto (Maven), análise por IA (OpenRouter com OAuth PKCE e Gemini), integração com o GitHub (OAuth 2.0 e `/search/code`) |
| Ambos | Testes (JUnit e testes de sistema), ensaio com duas máquinas, README e relatório |
