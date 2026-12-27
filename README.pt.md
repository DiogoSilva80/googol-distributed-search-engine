# Googol: motor de pesquisa distribuído (SD 2026/27)

> 🇬🇧 [English version](README.md)

O Googol é um motor de pesquisa de páginas Web escrito em **Java RMI**. Indexa automaticamente as
páginas a partir de URLs iniciais e dos que os utilizadores sugerem, e permite pesquisar páginas que
contêm um conjunto de palavras. Os resultados vêm ordenados pelo número de ligações recebidas e são
mostrados de 10 em 10.

O sistema é formado por seis programas, que podem correr em máquinas diferentes:

| Programa | Classe | Função |
|---|---|---|
| Fila de URLs | `queue.URLQueue` | Guarda os URLs por visitar e entrega cada um a um único Downloader |
| Downloader | `downloader.Downloader` | Descarrega e analisa páginas (jsoup) e envia-as aos Barrels por *reliable multicast*; podem correr vários em paralelo |
| Storage Barrel | `barrel.Barrel` | Guarda o índice invertido, replicado e persistente; responde às pesquisas |
| Gateway | `gateway.Gateway` | Única porta de entrada dos clientes: distribui as pesquisas pelos Barrels e envia as estatísticas em tempo real |
| Cliente | `client.Client` | Menu de consola para indexar URLs, pesquisar, ver ligações e estatísticas |
| Servidor web | `web.GoogolWebApplication` | Interface web (Spring Boot): as mesmas funcionalidades no browser; é um cliente RMI da Gateway |

## Requisitos

- **JDK 17 ou superior**, com `java` e `javac` no PATH (verificar com `java -version`).
- A biblioteca **jsoup** já vem incluída em `lib/jsoup-1.23.2.jar`.
- Servidor web: ligação à Internet na **primeira** compilação (o Maven wrapper descarrega o Maven e as
  bibliotecas do Spring Boot; não é preciso instalar o Maven).

## Estrutura

```
googol.properties   configuração (lida ao arrancar; alterar não exige recompilar)
lib/                jsoup-1.23.2.jar
src/common/         classes partilhadas (configuração, mensagens, normalização de texto e URLs)
src/queue/          fila de URLs
src/downloader/     Downloader e reliable multicast
src/barrel/         Storage Barrel
src/gateway/        Gateway
src/client/         cliente de consola
web/                servidor web: projeto Maven que compila também as fontes de src/
  src/main/java/web/      controllers, serviços (RMI, IA, GitHub), WebSocket, OAuth
  src/main/resources/     templates Thymeleaf, CSS/JS, application.properties (+ perfil https)
  chaves.exemplo.properties  modelo do ficheiro local com as chaves (chaves.properties)
arrancar-googol.bat compila e arranca tudo no Windows
RELATORIO.md        relatório da meta 1
RELATORIO_META2.md  relatório da meta 2
```

## Compilar

Na pasta do projeto:

**Windows (PowerShell)**
```powershell
javac -encoding UTF-8 -d out -cp lib\jsoup-1.23.2.jar (Get-ChildItem src -Recurse -Filter *.java).FullName
```

**Linux / macOS**
```bash
javac -encoding UTF-8 -d out -cp lib/jsoup-1.23.2.jar $(find src -name "*.java")
```

## Executar (uma máquina)

**Atalho no Windows:** duplo clique em `arrancar-googol.bat` compila e arranca todos os programas, cada
um na sua janela, e abre o browser.

Com o `googol.properties` incluído, tudo corre na mesma máquina sem alterar nada. Cada programa
corre num terminal próprio, a partir da pasta do projeto. No Linux/macOS o separador do classpath é
`:` em vez de `;` (ex.: `-cp "out:lib/jsoup-1.23.2.jar"`).

Ordem recomendada (os programas toleram outra ordem: esperam pelos que ainda não arrancaram):

```
java -cp "out;lib\jsoup-1.23.2.jar" gateway.Gateway
java -cp "out;lib\jsoup-1.23.2.jar" barrel.Barrel Barrel1
java -cp "out;lib\jsoup-1.23.2.jar" barrel.Barrel Barrel2
java -cp "out;lib\jsoup-1.23.2.jar" queue.URLQueue
java -cp "out;lib\jsoup-1.23.2.jar" downloader.Downloader
java -cp "out;lib\jsoup-1.23.2.jar" downloader.Downloader
java -cp "out;lib\jsoup-1.23.2.jar" client.Client
```

E o servidor web, na pasta `web`, depois de compilado (ver a secção seguinte):

```
java -jar target\googol-web-2.0.jar
```

- O **nome do Barrel** é obrigatório e identifica o seu ficheiro de dados. Dois Barrels nunca podem
  ter o mesmo nome.
- Pode haver vários Downloaders e vários clientes.
- Todos os programas aceitam, como último argumento, o caminho de outro ficheiro de configuração
  (por omissão usam o `googol.properties` da pasta atual).
- Para terminar um programa: `Ctrl+C`.

## Servidor web

Compilar e arrancar, na pasta `web` (é preciso a variável `JAVA_HOME` a apontar para o JDK, por
exemplo `$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"` no PowerShell). O `package` também corre
os testes, se existirem; para compilar mais depressa: `mvnw package -DskipTests`.

**Windows (PowerShell)**
```powershell
.\mvnw.cmd package
java -jar target\googol-web-2.0.jar
```

**Linux / macOS**
```bash
./mvnw package
java -jar target/googol-web-2.0.jar
```

- O servidor fica em `http://localhost:8080` (porto em `web/src/main/resources/application.properties`).
- Lê o `googol.properties` para saber onde está a Gateway: o da pasta atual ou, se não existir, o da
  pasta acima (a raiz do projeto). Também aceita o caminho de outro ficheiro como argumento.
- Pode arrancar antes da Gateway: liga-se a ela no primeiro pedido.
- Os segredos das integrações (chaves e credenciais OAuth) ficam em `web/chaves.properties`, copiar 
  `web/chaves.exemplo.properties` e preencher. O servidor lê-o da pasta onde é arrancado (por isso 
  arrancar na pasta `web`). Sem ele, o servidor arranca na mesma: pesquisa, indexação, ligações e 
  estatísticas funcionam; a IA de reserva e o GitHub ficam desativados.

| Chave em `chaves.properties` | Para quê | Onde se obtém |
|---|---|---|
| `googol.ai.gemini.key` | IA de reserva (Gemini) | [aistudio.google.com/apikey](https://aistudio.google.com/apikey) |
| `googol.github.client-id`, `googol.github.client-secret` | Indexar ficheiros do GitHub (OAuth 2.0) | OAuth App do GitHub (secção "GitHub") |
| `googol.ssl.password` | HTTPS (opcional) | palavra-passe escolhida ao criar o certificado |

O OpenRouter (IA principal) não precisa de chave no servidor: cada utilizador entra com a sua conta.

### Análise por IA (configuração)

A página de resultados tem uma análise da pesquisa gerada por IA:

- **IA principal, OpenRouter:** cada utilizador entra com a sua conta em
  [openrouter.ai](https://openrouter.ai), pela ligação "Iniciar sessão no OpenRouter" da página de
  resultados (OAuth 2.0 com PKCE). Não é preciso configurar nada no servidor. O modelo gratuito usado
  (`googol.ai.openrouter.model` em `application.properties`) permite 50 pedidos por dia por conta; se
  o fornecedor desse modelo estiver sobrecarregado, o OpenRouter tenta os modelos gratuitos de
  `googol.ai.openrouter.fallback-models`.
- **IA de reserva, Google Gemini:** só é usada se o OpenRouter falhar (sem sessão iniciada, limite
  atingido, erro ou timeout). Precisa de uma chave gratuita, criada em
  [aistudio.google.com/apikey](https://aistudio.google.com/apikey), em `web/chaves.properties`:
  ```
  googol.ai.gemini.key=<chave>
  ```
- Sem sessão no OpenRouter e sem chave do Gemini, a página mostra que a análise não está disponível
  (o resto funciona normalmente).

### GitHub (configuração)

Na página de resultados, o botão "Indexar 5 ficheiros do GitHub com estes termos" pesquisa no GitHub
(endpoint `/search/code`) ficheiros que contenham os termos e pede a indexação dos seus URLs. O
utilizador inicia sessão com a sua conta do GitHub (OAuth 2.0). O servidor precisa de uma OAuth App:

1. Em [github.com/settings/developers](https://github.com/settings/developers), "New OAuth App":
   - Homepage URL: `http://localhost:8080`
   - Redirect URI (antes "Authorization callback URL"): `http://localhost:8080/auth/github/callback`
   - Com HTTPS, acrescentar outro Redirect URI ("Add redirect URI"): `https://localhost:8443/auth/github/callback`
2. Copiar o Client ID e gerar um Client secret para `web/chaves.properties`:
   ```
   googol.github.client-id=<client id>
   googol.github.client-secret=<client secret>
   ```
Sem estes valores, o painel indica que a integração não está configurada.

### HTTPS (opcional)

O servidor pode servir só por HTTPS, na porta 8443, com um certificado autoassinado:

1. Na pasta `web`, criar o certificado (o `keytool` vem com o Java) e escolher uma palavra-passe:
   ```
   keytool -genkeypair -alias googol -keyalg RSA -keysize 2048 -storetype PKCS12 -keystore googol.p12 -validity 365 -dname "CN=localhost" -ext "SAN=dns:localhost,ip:127.0.0.1" -storepass <palavra-passe>
   ```
2. Em `web/chaves.properties`: `googol.ssl.password=<palavra-passe>`
3. Arrancar com o perfil `https`:
   ```
   java -jar target/googol-web-2.0.jar --spring.profiles.active=https
   ```
4. Abrir `https://localhost:8443`. O browser avisa que o certificado não é de confiança (é
   autoassinado): aceitar uma vez ("Avançado" → "Continuar para localhost").

As estatísticas passam a usar `wss://` sozinhas e o cookie da sessão só é enviado por HTTPS. O
`googol.p12` (chave privada) não vai para o repositório.

### Usar o servidor web

| Página | O que faz |
|---|---|
| `/` | Pesquisar, pedir a indexação de um URL e consultar as páginas com ligação para um URL |
| `/search?q=...` | Resultados de 10 em 10 (título, URL, citação, ligações recebidas), com "Anterior" e "Seguinte"; cada resultado tem a ligação para as páginas que apontam para ele; por cima, a análise da pesquisa gerada por IA; por baixo, o botão para indexar 5 ficheiros do GitHub com os mesmos termos |
| `/backlinks?url=...` | Páginas com ligação para o URL |
| `/auth/openrouter/login` | Início de sessão no OpenRouter (a partir da página de resultados) |
| `/auth/github/login` | Início de sessão no GitHub (pedido automaticamente pelo botão de indexação, se necessário) |
| `/stats` | Estatísticas em tempo real (10 pesquisas mais comuns, Barrels ativos com o tamanho do índice e o tempo médio de resposta em décimas de segundo); atualiza-se sozinha por WebSocket sempre que mudam |

## Executar em duas máquinas

Copiar o projeto compilado para as duas máquinas e ajustar o `googol.properties` de cada uma. A
distribuição usada na demonstração:

| | Máquina #1 | Máquina #2 |
|---|---|---|
| Programas | Gateway, URLQueue, Barrel, Downloader, Client | Barrel, servidor web e browser |
| `rmi.host` (onde está a fila) | IP da #1 | IP da #1 |
| `gateway.host` (onde está a Gateway) | IP da #1 | IP da #1 |
| `rmi.hostname.local` (IP **desta** máquina) | IP da #1 | IP da #2 |

- Os dois Barrels têm de ter nomes diferentes (ex.: `Barrel1` na #1 e `Barrel2` na #2).

- O servidor web corre na #2 com o `googol.properties` da #2 (`gateway.host` = IP da #1). Precisa
  do `web/chaves.properties` (e do `googol.p12`, com HTTPS) também na #2: não estão no repositório.
- O browser deve estar na mesma máquina do servidor web (`http://localhost:8080`): os endereços de
  regresso do OAuth (GitHub e OpenRouter) estão registados para `localhost`.
- Num smartphone na mesma rede, as páginas abrem em `http://<IP da #2>:8080` e adaptam-se ao ecrã
  (pesquisa, indexação, ligações, estatísticas e a análise pela IA de reserva); os logins OAuth só
  funcionam a partir de `localhost`.
- As máquinas têm de estar na mesma rede, e a firewall tem de permitir o `java`. O RMI usa os portos
  dos registries (`rmi.port`, `gateway.port`) e portos dinâmicos para os objetos remotos.

## Usar o cliente

| Opção | O que faz |
|---|---|
| `1` | Indexar um URL (entra no início da fila) |
| `2` | Pesquisar. Os resultados aparecem de 10 em 10: `s` seguinte, `a` anterior, `l N` páginas com ligação para o resultado N, `m` voltar ao menu |
| `3` | Páginas com ligação para um URL |
| `4` | Estatísticas em tempo real (atualizadas só quando mudam); Enter volta ao menu |
| `0` | Sair |

## Configuração (`googol.properties`)

| Chave | Significado |
|---|---|
| `rmi.host`, `rmi.port` | Máquina e porto do RMI registry da fila de URLs |
| `rmi.hostname.local` | IP desta máquina, anunciado nas referências remotas (necessário para os callbacks entre máquinas) |
| `rmi.timeout.ms` | Tempo máximo para ligar a outra máquina e esperar a resposta de uma chamada remota |
| `queue.name` | Nome da fila no registry |
| `queue.seeds` | URLs iniciais, separados por vírgulas (vazio por omissão: a indexação começa com os URLs pedidos pelos utilizadores) |
| `queue.max.retries` | Novas tentativas para um URL cujo download falhou com um erro temporário |
| `queue.downloader.check.ms` | Intervalo entre verificações (ping) dos Downloaders com um URL em curso; se um morrer, o URL volta à fila |
| `queue.data.file` | Ficheiro onde a fila guarda os URLs por visitar, os já vistos e as tentativas |
| `queue.save.interval.ms` | Intervalo entre gravações do estado da fila |
| `gateway.host`, `gateway.port`, `gateway.name` | Máquina, porto do registry e nome da Gateway |
| `gateway.barrel.timeout.ms` | Tempo sem heartbeat até a Gateway retirar um Barrel da lista |
| `gateway.queue.retry.ms` | Intervalo entre tentativas de reenviar à fila os URLs pedidos enquanto ela estava em baixo |
| `gateway.data.file` | Ficheiro onde a Gateway guarda os URLs pendentes e as contagens de pesquisas |
| `gateway.save.interval.ms` | Intervalo entre gravações das contagens de pesquisas |
| `downloader.delay.ms` | Pausa entre páginas de cada Downloader |
| `downloader.reconnect.ms` | Intervalo entre verificações da fila e da lista de Barrels |
| `multicast.retry.ms` | Intervalo entre retransmissões a um Barrel que não respondeu |
| `barrel.data.dir` | Pasta onde os Barrels guardam o índice |
| `barrel.save.interval.ms` | Intervalo entre gravações do índice |
| `barrel.heartbeat.ms` | Intervalo entre heartbeats de cada Barrel na Gateway |
| `client.retry.ms` | Intervalo entre tentativas do cliente quando a Gateway não responde |
| `client.retry.attempts` | Tentativas de um pedido antes de o cliente desistir e voltar ao menu |
| `web.retry.ms` | Intervalo entre tentativas do servidor web quando a Gateway não responde (curto: o utilizador está à espera da página) |
| `web.retry.attempts` | Tentativas de um pedido do servidor web antes de mostrar "Gateway indisponível" |
| `web.stats.check.ms` | Intervalo entre verificações (ping) da Gateway pelo servidor web, para voltar a subscrever as estatísticas se ela cair ou reiniciar |

Erros de configuração (ficheiro inexistente, valor inválido, porto ocupado) aparecem numa linha
`Error: ...` e o programa termina.

## Apagar os dados de teste

- Cada Barrel guarda o índice em `data/<nome>.ser`.
- A Gateway guarda o seu estado em `data/gateway-state.ser`.
- A fila de URLs guarda o seu estado em `data/queue-state.ser`.

Para começar do zero, parar a Gateway, a fila e todos os Barrels e apagar a pasta `data/` em **todas** as
máquinas. Um Barrel que arranca copia o índice de outro Barrel ativo, por isso, se algum continuar
ligado, os dados voltam.
