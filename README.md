# Googol: Distributed Search Engine

> 🇵🇹 [Versão em português](README.pt.md)

A distributed web search engine written in **Java RMI**, with a **Spring Boot** web interface, built for the Distributed Systems course (2026/27, Milestones 1 and 2) at the University of Coimbra.

Googol automatically crawls and indexes web pages, starting from seed URLs and from URLs submitted by users. Users can search for pages containing a set of words; results are ranked by number of incoming links and shown 10 at a time.

## ✨ Highlights
- **6 independent programs** that can run on different machines
- **Web interface** (Spring Boot MVC + Thymeleaf) that is just another RMI client of the Gateway, so web and console users see the same data
- **Parallel crawling** with multiple Downloaders (jsoup)
- **Replicated, persistent inverted index**, kept consistent through **reliable multicast** with retransmission
- **Fault tolerance:** heartbeats, automatic Barrel removal and re-sync, URLs returned to the queue if a Downloader dies, client retries
- **Real-time statistics** pushed to console clients via RMI callbacks and to browsers via **WebSocket**
- **AI analysis** of search results: OpenRouter (OAuth 2.0 with PKCE), with Google Gemini as fallback
- **GitHub integration:** index 5 files matching the search terms (OAuth 2.0 + `/search/code`)
- Optional **HTTPS** profile and smartphone-friendly pages
- Fully configurable through a properties file (no recompilation needed)

## 🏗️ Architecture

```mermaid
flowchart LR
    C[Client] -->|RMI| G[Gateway]
    BR[Browser] <-->|"HTTP(S) + WebSocket"| W[Web server]
    W <-->|"RMI + callbacks"| G
    W -->|REST| X[OpenRouter / Gemini / GitHub]
    G -->|search| B1[(Barrel 1)]
    G -->|search| B2[(Barrel 2)]
    G -->|new URLs| Q[URL Queue]
    Q -->|next URL| D1[Downloader]
    Q -->|next URL| D2[Downloader]
    D1 -->|reliable multicast| B1
    D1 -->|reliable multicast| B2
    D2 -->|reliable multicast| B1
    D2 -->|reliable multicast| B2
    B1 -.heartbeat.-> G
    B2 -.heartbeat.-> G
```

| Program | Class | Role |
|---|---|---|
| URL Queue | `queue.URLQueue` | Stores URLs to visit and hands each one to a single Downloader |
| Downloader | `downloader.Downloader` | Downloads and parses pages (jsoup) and sends them to the Barrels via reliable multicast. Several can run in parallel |
| Storage Barrel | `barrel.Barrel` | Stores the replicated, persistent inverted index and answers searches |
| Gateway | `gateway.Gateway` | Single entry point for clients. Distributes searches across Barrels and pushes real-time statistics |
| Client | `client.Client` | Console menu to index URLs, search, view backlinks and statistics |
| Web server | `web.GoogolWebApplication` | Spring Boot web interface with the same features in the browser; an RMI client of the Gateway |

## 📋 Requirements
- **JDK 17+** (`java` and `javac` on the PATH; check with `java -version`)
- **jsoup** is already bundled at `lib/jsoup-1.23.2.jar`
- **Web server:** Internet access for the **first** build (the Maven wrapper downloads Maven and Spring Boot; no Maven install needed)

## 📁 Project structure
```
googol.properties   configuration, read at startup
lib/                jsoup-1.23.2.jar
src/common/         shared classes (config, messages, text/URL normalization)
src/queue/          URL Queue
src/downloader/     Downloader + reliable multicast
src/barrel/         Storage Barrel
src/gateway/        Gateway
src/client/         Client
web/                web server: Maven project that also compiles the sources in src/
  src/main/java/web/         controllers, services (RMI, AI, GitHub), WebSocket, OAuth
  src/main/resources/        Thymeleaf templates, CSS/JS, application.properties (+ https profile)
  chaves.exemplo.properties  template for the local secrets file (chaves.properties)
arrancar-googol.bat Windows launcher: builds and starts everything
RELATORIO.md        Milestone 1 report (Portuguese)
RELATORIO_META2.md  Milestone 2 report (Portuguese)
```

## 🔨 Build
Run from the project root.

**Linux / macOS**
```bash
javac -encoding UTF-8 -d out -cp lib/jsoup-1.23.2.jar $(find src -name "*.java")
```

**Windows (PowerShell)**
```powershell
javac -encoding UTF-8 -d out -cp lib\jsoup-1.23.2.jar (Get-ChildItem src -Recurse -Filter *.java).FullName
```

## ▶️ Run on a single machine
**Windows shortcut:** double-click `arrancar-googol.bat` to build and start every program, each in its own window, and open the browser.

Or start them by hand. The bundled `googol.properties` works out of the box. Start each program in its own terminal from the project root.
Recommended order (programs also tolerate other orders and wait for missing ones):

**Linux / macOS**
```bash
java -cp "out:lib/jsoup-1.23.2.jar" gateway.Gateway
java -cp "out:lib/jsoup-1.23.2.jar" barrel.Barrel Barrel1
java -cp "out:lib/jsoup-1.23.2.jar" barrel.Barrel Barrel2
java -cp "out:lib/jsoup-1.23.2.jar" queue.URLQueue
java -cp "out:lib/jsoup-1.23.2.jar" downloader.Downloader
java -cp "out:lib/jsoup-1.23.2.jar" downloader.Downloader
java -cp "out:lib/jsoup-1.23.2.jar" client.Client
```
On Windows, use `;` as the classpath separator: `-cp "out;lib\jsoup-1.23.2.jar"`.

Notes:
- The **Barrel name is required** and identifies its data file. Two Barrels must never share a name.
- You can run several Downloaders and several Clients.
- Every program accepts an optional last argument: the path to another configuration file (default: `googol.properties` in the current folder).
- Stop any program with `Ctrl+C`.

## 🖥️ Web server
Build and start it from the `web` folder, with `JAVA_HOME` pointing to your JDK:

**Linux / macOS**
```bash
./mvnw package
java -jar target/googol-web-2.0.jar
```

**Windows (PowerShell)**
```powershell
.\mvnw.cmd package
java -jar target\googol-web-2.0.jar
```

Then open `http://localhost:8080`. The server reads `googol.properties` from the current folder or the one above, and can start before the Gateway.

| Page | What it does |
|---|---|
| `/` | Search, submit a URL for indexing, look up backlinks |
| `/search?q=...` | Results 10 at a time, with the AI analysis and the GitHub indexing button |
| `/backlinks?url=...` | Pages that link to the URL |
| `/stats` | Real-time statistics over WebSocket |

### Integrations (optional)
Copy `web/chaves.exemplo.properties` to `web/chaves.properties` and fill in what you need. That file is git-ignored: **never commit it**. Without it, search, indexing, backlinks and statistics still work.

| Key | Used for | Where to get it |
|---|---|---|
| `googol.ai.gemini.key` | Fallback AI (Gemini) | [aistudio.google.com/apikey](https://aistudio.google.com/apikey) |
| `googol.github.client-id`, `googol.github.client-secret` | Indexing GitHub files | [OAuth App](https://github.com/settings/developers) with callback `http://localhost:8080/auth/github/callback` |
| `googol.ssl.password` | HTTPS | The password chosen when creating the certificate |

OpenRouter, the main AI, needs no server key: each user signs in with their own account from the results page.

### HTTPS (optional)
From the `web` folder, create a self-signed certificate, set `googol.ssl.password` in `chaves.properties`, and start with the `https` profile:
```
keytool -genkeypair -alias googol -keyalg RSA -keysize 2048 -storetype PKCS12 -keystore googol.p12 -validity 365 -dname "CN=localhost" -ext "SAN=dns:localhost,ip:127.0.0.1" -storepass <password>
java -jar target/googol-web-2.0.jar --spring.profiles.active=https
```
Open `https://localhost:8443` and accept the browser warning. For GitHub sign-in over HTTPS, also register `https://localhost:8443/auth/github/callback`.

## 🌐 Run on two machines
Copy the compiled project to both machines and adjust each `googol.properties`:

| Setting | Machine #1 | Machine #2 |
|---|---|---|
| Programs | Gateway, URLQueue, Barrel, Downloader, Client | Barrel, web server and browser |
| `rmi.host` (where the queue runs) | IP of #1 | IP of #1 |
| `gateway.host` (where the Gateway runs) | IP of #1 | IP of #1 |
| `rmi.hostname.local` (IP of **this** machine) | IP of #1 | IP of #2 |

- Give the Barrels different names (e.g. `Barrel1` on #1, `Barrel2` on #2).
- Machine #2 also needs its own `web/chaves.properties` (and `googol.p12` for HTTPS).
- Open the browser on the web server's machine: the OAuth callbacks are registered for `localhost`. Other devices on the network can use everything except the OAuth sign-ins.
- Both machines must be on the same network and the firewall must allow `java`. RMI uses the registry ports (`rmi.port`, `gateway.port`) plus dynamic ports for remote objects.

## 💻 Using the client

| Option | Action |
|---|---|
| `1` | Index a URL (added to the front of the queue) |
| `2` | Search. Results shown 10 at a time: `s` next, `a` previous, `l N` pages linking to result N, `m` back to menu |
| `3` | Show pages that link to a given URL |
| `4` | Real-time statistics (refreshed only on change). Press Enter to return |
| `0` | Exit |

## ⚙️ Configuration (`googol.properties`)

| Key | Meaning |
|---|---|
| `rmi.host`, `rmi.port` | Host and port of the URL Queue's RMI registry |
| `rmi.hostname.local` | This machine's IP, advertised in remote references (needed for cross-machine callbacks) |
| `rmi.timeout.ms` | Max time to connect to another machine and wait for a remote call |
| `queue.name` | Queue name in the registry |
| `queue.seeds` | Comma-separated seed URLs (empty by default: crawling starts from user-submitted URLs) |
| `queue.max.retries` | Retries for a URL that failed with a temporary error |
| `queue.downloader.check.ms` | Ping interval for Downloaders working on a URL; if one dies, the URL goes back to the queue |
| `queue.data.file` | File where the queue saves pending URLs, seen URLs and retry counts |
| `queue.save.interval.ms` | Interval between queue state saves |
| `gateway.host`, `gateway.port`, `gateway.name` | Gateway host, registry port and name |
| `gateway.barrel.timeout.ms` | Time without a heartbeat before the Gateway drops a Barrel |
| `gateway.queue.retry.ms` | Interval to resend URLs requested while the queue was down |
| `gateway.data.file` | File where the Gateway saves pending URLs and search counts |
| `gateway.save.interval.ms` | Interval between search count saves |
| `downloader.delay.ms` | Pause between pages for each Downloader |
| `downloader.reconnect.ms` | Interval to re-check the queue and the Barrel list |
| `multicast.retry.ms` | Retransmission interval to a Barrel that did not acknowledge |
| `barrel.data.dir` | Folder where Barrels store their index |
| `barrel.save.interval.ms` | Interval between index saves |
| `barrel.heartbeat.ms` | Interval between each Barrel's heartbeat to the Gateway |
| `client.retry.ms` | Interval between client retries when the Gateway does not respond |
| `client.retry.attempts` | Attempts per request before the client gives up and returns to the menu |
| `web.retry.ms` | Interval between web server retries when the Gateway does not respond |
| `web.retry.attempts` | Attempts per web request before showing the Gateway as unavailable |
| `web.stats.check.ms` | Interval between web server pings to the Gateway, used to resubscribe to statistics after a restart |

Configuration errors (missing file, invalid value, port in use) print a single `Error: ...` line and the program exits.

## 🧹 Resetting test data
- Each Barrel stores its index in `data/<name>.ser`
- The Gateway stores its state in `data/gateway-state.ser`
- The URL Queue stores its state in `data/queue-state.ser`

To start fresh, stop the Gateway, the Queue and **all** Barrels, then delete the `data/` folder on **all** machines. A starting Barrel copies its index from any active Barrel, so if one is still running the old data will come back.

## 👤 Author
**Diogo Silva**, Computer Engineering @ University of Coimbra
