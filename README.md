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

UTCP lets an AI application use APIs without code written for each API.
What is specific to an API lives in its manual, which the API provider publishes; the application only lists the manuals to register.
The application code hands the registered tools to the LLM and runs the tool calls the LLM asks for, by name.
To use another API, add its manual to the configuration; the code does not change.

List the manuals in the client configuration (`utcp-config.yaml`):

```yaml
variables:
  weather__api_API_KEY: your-api-key
manual_call_templates:
  - name: weather_api
    call_template_type: http
    http_method: GET
    url: https://api.example.com/utcp
```

The application code is the same whatever the manuals describe.
`Model` stands for the client of your LLM; this example needs `utcp-core` and `utcp-http`.

```java
import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public class Agent {

    /** A tool call that the model asks for. */
    record ToolCall(String name, Map<String, Object> arguments) {
    }

    /** Your LLM client: sends the request with the tool definitions and returns the tool calls the model asks for. */
    interface Model {
        List<ToolCall> chat(String request, List<Map<String, Object>> toolDefinitions);
    }

    static void answer(Model model, String request) {
        try (UtcpClient client = Utcp.createClient(Path.of("."), Path.of("utcp-config.yaml"))) {
            // Offer the model the registered tools that match the request, as name, description, and JSON Schema.
            List<Map<String, Object>> definitions = client.searchTools(request, 10).stream()
                    .map(Agent::definition)
                    .toList();
            // Run each tool call by name. Nothing here depends on which APIs the manuals describe.
            for (ToolCall call : model.chat(request, definitions)) {
                Object result = client.callTool(call.name(), call.arguments());
                System.out.println(call.name() + " -> " + result);
            }
        }
    }

    private static Map<String, Object> definition(Tool tool) {
        return Map.of("name", tool.name(), "description", tool.description(), "parameters", tool.inputs().toMap());
    }
}
```

A real application sends each tool result back to the model and repeats until the model answers.
The [Ollama sample](utcp-examples/README.md#let-a-local-llm-call-the-tools) is a complete, runnable version of this loop with a local LLM.
`client.callTool(name, arguments)` can also be called directly, without an LLM, as the other samples do.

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
| Full verification: formatting, static analysis (Error Prone, NullAway, SpotBugs, Checkstyle), Javadoc, unit and integration tests, architecture tests, and coverage thresholds | `./mvnw clean verify` |
| Fix formatting | `./mvnw spotless:apply` |
| Spell check | `cspell --no-progress "**/*.{java,md,xml,yml,yaml,json,properties}" ".github/**/*.yml"` |
| Markdown lint | `markdownlint-cli2 "**/*.md" "#**/target/**"` |
| SonarQube quality gate | `docker compose up -d`, then `SONAR_TOKEN=<token> ./mvnw clean verify -Psonar` |

SonarQube runs locally from `compose.yaml` on `127.0.0.1:9000`, and the analysis results stay on your machine.
On a fresh instance, create an analysis token in the SonarQube UI and pass it as `SONAR_TOKEN`.

## Security considerations

The library follows the UTCP specification. The following concerns come from what the specification allows or leaves open; check them before you register manuals from sources you do not control.

- **`auth_tools` follows the OpenAPI document.** As the specification defines, `auth_tools` is applied to every operation that the OpenAPI document marks as requiring authentication, wherever its `servers` point. If a remotely fetched OpenAPI document is tampered with, your credentials can be sent to another HTTPS host on the first request. Register OpenAPI documents only from origins you trust, or review the document and register it with the `file` protocol.
- **Processes started by `cli` tools can outlive a timeout.** On a timeout the library stops the command and the descendants it has seen. A descendant started and orphaned between two checks, or one that moved to a new session, is not found, because Java's `ProcessBuilder` cannot start a command in its own process group.
- **`declare -i` in `cli` commands.** Placeholders in bash arithmetic contexts are rejected, but an assignment to a variable declared with `declare -i` is evaluated as arithmetic and cannot be detected from the command text. Do not assign tool arguments to integer variables.
- **`file` on platforms without `SecureDirectoryStream`.** Where the JDK does not provide `java.nio.file.SecureDirectoryStream` (for example on Windows, and on macOS with JDK 21; JDK 25 on macOS provides it), the root directory check and the read are separate steps, so another process that can replace directories under the root can make the read leave the root.

## References

| Source | Version | How this library uses it |
| --- | --- | --- |
| [UTCP specification](https://github.com/universal-tool-calling-protocol/utcp-specification) (the documents under `docs/` and the API reference under `docs/api/`) | Document version 1.1, commit [`4a9ed93`](https://github.com/universal-tool-calling-protocol/utcp-specification/tree/4a9ed936a863a1f5d13ad8ef1b2b8a9783d459d6) (2026-09-16) | The basis of the implementation: protocols, behavior, data fields, defaults, and the security rules |
| [python-utcp](https://github.com/universal-tool-calling-protocol/python-utcp), the Python SDK (MPL-2.0) | Commit [`bb8e2f6`](https://github.com/universal-tool-calling-protocol/python-utcp/tree/bb8e2f6f6f78f4f773ff383a4e065523b0b1297a) (2026-10-25), `utcp` 1.2.0 | Verification material only: JSON interoperability tests and behavior comparisons. No code is copied or translated from it |

## License

[MIT](LICENSE)
