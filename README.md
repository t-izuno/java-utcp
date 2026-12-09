# java-utcp

[日本語](README.ja.md)

A Java 21 implementation of the [Universal Tool Calling Protocol (UTCP)](https://github.com/universal-tool-calling-protocol/utcp-specification), version 1.1.
UTCP is an open standard that lets AI agents call any API directly, without extra middleware: a UTCP manual describes the tools and how to call them, and the client calls them over their own protocols.

java-utcp provides a synchronous client API that runs on virtual threads, every protocol defined in the specification, and conversion of OpenAPI documents into UTCP tools.

## Install

The library is not published to a Maven repository yet.
Build it from source and install it into your local Maven repository:

```bash
git clone https://github.com/t-izuno/java-utcp.git
cd java-utcp
./mvnw install
```

Building needs JDK 21 or later; the Maven Wrapper (`./mvnw`) downloads Maven itself.

Then add `utcp-core` and the protocol modules you need to your project.
The modules share the groupId `io.nncdevel.utcp` and the version `0.1.0-SNAPSHOT`:

```xml
<dependency>
  <groupId>io.nncdevel.utcp</groupId>
  <artifactId>utcp-core</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
<dependency>
  <groupId>io.nncdevel.utcp</groupId>
  <artifactId>utcp-http</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

Protocol modules register themselves through `ServiceLoader`, so having one on the class path is enough to use its protocol.

## Modules

| Module | Contents |
| --- | --- |
| `utcp-core` | Data model, plugin registration, variable substitution, tool repository, tool search, post-processing, and `UtcpClient` |
| `utcp-openapi` | Conversion of OpenAPI 2.0, 3.0, and 3.1 documents into UTCP manuals |
| `utcp-http` | The `http`, `sse`, and `streamable_http` protocols and URL validation |
| `utcp-text` | The `text` protocol (reads a manual passed as a string) |
| `utcp-file` | The `file` protocol (reads a manual from a file) |
| `utcp-cli` | The `cli` protocol |
| `utcp-mcp` | The `mcp` protocol |
| `utcp-websocket` | The `websocket` protocol |
| `utcp-socket` | The `tcp` and `udp` protocols |
| `utcp-examples` | Samples that call the OpenWeatherMap API, and a stub server for their tests (not published) |
| `utcp-architecture-tests` | ArchUnit rules shared by the architecture tests of every module (not published) |

## Usage

This example registers a manual served over HTTP, searches its tools, and calls one.
It needs `utcp-core` and `utcp-http`.

```java
import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public class Main {
    public static void main(String[] args) {
        Map<String, Object> config = Map.of(
                "variables", Map.of("weather__api_API_KEY", "your-api-key"),
                "manual_call_templates", List.of(Map.of(
                        "name", "weather_api",
                        "call_template_type", "http",
                        "http_method", "GET",
                        "url", "https://api.example.com/utcp")));

        try (UtcpClient client = Utcp.createClient(Path.of("."), config)) {
            for (Tool tool : client.searchTools("weather", 5)) {
                System.out.println(tool.name() + ": " + tool.description());
            }
            Object result = client.callTool("weather_api.get_weather", Map.of("location", "London"));
            System.out.println(result);
        }
    }
}
```

Points to know:

- Tool names take the form `manual.tool`, such as `weather_api.get_weather`.
- Variables such as `${API_KEY}` in a manual are looked up in the namespace of the manual: `_` in the manual name is doubled and the result is joined to the variable name with `_`, so `API_KEY` of `weather_api` is `weather__api_API_KEY`.
  Values come from the configuration's `variables`, then the variable loaders (such as a `.env` file), then the environment variables.
- Tool arguments and results are plain `Map`, `List`, `String`, `Number`, `Boolean`, and `null` values.
- The client also reads its configuration from a JSON or YAML file: `Utcp.createClient(rootDir, Path.of("utcp-config.yaml"))`.

For complete, runnable programs, see the [samples](utcp-examples/README.md), which call the free OpenWeatherMap APIs through UTCP manuals, OpenAPI conversion, the `cli` protocol, and the `mcp` protocol.

## Verify

| Purpose | Command |
| --- | --- |
| Full verification: formatting, static analysis (Error Prone, NullAway, SpotBugs, Checkstyle), Javadoc, unit and integration tests, architecture tests, and coverage thresholds | `./mvnw verify` |
| Fix formatting | `./mvnw spotless:apply` |
| Spell check | `cspell --no-progress "**/*.{java,md,xml,yml,yaml,json,properties}" ".github/**/*.yml"` |
| Markdown lint | `markdownlint-cli2 "docs/**/*.md" "**/README*.md" CLAUDE.md` |
| SonarQube quality gate | `docker compose up -d`, then `SONAR_TOKEN=<token> ./mvnw verify -Psonar` |

SonarQube runs locally from `compose.yaml` on `127.0.0.1:9000`, and the analysis results stay on your machine.
On a fresh instance, create an analysis token in the SonarQube UI and pass it as `SONAR_TOKEN`.

## References

| Source | Version | How this library uses it |
| --- | --- | --- |
| [UTCP specification](https://github.com/universal-tool-calling-protocol/utcp-specification) (the documents under `docs/` and the API reference under `docs/api/`) | Document version 1.1, commit [`4a9ed93`](https://github.com/universal-tool-calling-protocol/utcp-specification/tree/4a9ed936a863a1f5d13ad8ef1b2b8a9783d459d6) (2026-09-16) | The basis of the implementation: protocols, behavior, data fields, defaults, and the security rules |
| [python-utcp](https://github.com/universal-tool-calling-protocol/python-utcp), the Python SDK (MPL-2.0) | Commit [`bb8e2f6`](https://github.com/universal-tool-calling-protocol/python-utcp/tree/bb8e2f6f6f78f4f773ff383a4e065523b0b1297a) (2026-10-25), `utcp` 1.2.0 | Verification material only: JSON interoperability tests and behavior comparisons. No code is copied or translated from it |

## License

[MIT](LICENSE)
