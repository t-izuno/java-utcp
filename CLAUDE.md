# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project status

java-utcp is a Java 21 implementation of the [UTCP specification](https://github.com/universal-tool-calling-protocol/utcp-specification) (groupId and base package `io.nncdevel.utcp`, Maven, MIT license).
Work proceeds task by task according to the plan below.

- `docs/design.md`: the design (authoritative for decisions and their reasons)
- `docs/task.md`: the execution plan (TASK-001 to TASK-050, with status and dependencies)

Read both before starting a task. Follow the workflow rules in `docs/task.md` (status updates, do not start a task whose dependencies are not done).
If the code and `docs/design.md` disagree, report the divergence instead of silently aligning one to the other.

## Language of documents

- `docs/design.md` and `docs/task.md` are written in Japanese.
- Everything else (README files, this file, Javadoc, code comments) is written in English.

## Commands

Maven runs on JDK 21 or later and compiles with `--release 21`. `.mvn/jvm.config` holds the JVM options Error Prone needs; do not remove them.

| Purpose | Command |
| --- | --- |
| Full verification: Spotless, Error Prone + NullAway, SpotBugs + Find Security Bugs, Checkstyle, unit tests (`*Test`), integration tests (`*IT`), ArchUnit, JaCoCo thresholds | `mvn verify` |
| Fix formatting (run before `mvn verify`) | `mvn spotless:apply` |
| One module and the modules it needs | `mvn verify -pl <module> -am` |
| Single unit test | `mvn test -pl <module> -am -Dtest=<Class>#<method> -Dsurefire.failIfNoSpecifiedTests=false` |
| Single integration test | `mvn verify -pl <module> -am -Dit.test=<Class> -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false` |
| SonarQube quality gate | `docker compose up -d`, then `SONAR_TOKEN=<token> mvn verify -Psonar` |
| Markdown lint | `markdownlint-cli2 "docs/**/*.md" "**/README.md" CLAUDE.md` |

Before reporting a task complete, run `mvn spotless:apply`, then `mvn verify`, and `markdownlint-cli2` when Markdown changed. All must pass.
Compiler warnings fail the build (`-Werror`), and NullAway treats every type in `io.nncdevel.utcp` as non-null unless it is annotated with JSpecify `@Nullable`.
Line coverage must stay at or above 80% and branch coverage at or above 70% per module (`coverage.check.skip` turns the check off only for modules without library code).
Checkstyle requires Javadoc on public types and methods in main sources.
SpotBugs exclusions live in `config/spotbugs-exclude.xml`, and every entry needs a reason.

SonarQube runs from `compose.yaml` on `127.0.0.1:9000` and keeps the results on this machine. On a fresh instance, create an analysis token in the UI (or `POST /api/user_tokens/generate`) and pass it as `SONAR_TOKEN`.

## Architecture

Multi-module Maven project: `utcp-core` plus one module per protocol family (`utcp-openapi`, `utcp-http`, `utcp-text`, `utcp-file`, `utcp-cli`, `utcp-mcp`, `utcp-websocket`, `utcp-socket`), `utcp-examples`, and `utcp-architecture-tests`. The last two are not published.

Key points that span several modules:

- **Plugin registration**: protocols, auth types, variable loaders, repositories, search strategies, and post-processors are registered into a `UtcpRegistry` instance by `UtcpPlugin` implementations found via `ServiceLoader`. JSON polymorphism (`call_template_type`, `auth_type`, ...) is resolved by a custom Jackson deserializer that looks up the registry, not by `@JsonSubTypes`. Duplicate type names are rejected unless override is explicit.
- **Protocol lifecycle**: stateless protocols (HTTP family) are shared instances; protocols holding connections or processes (MCP, WebSocket) are registered as factories, created per client, and closed with the client.
- **API style**: synchronous API on virtual threads. Streaming results use `ToolStream` (`Iterator` + `AutoCloseable`). Tool arguments and results are plain `Map`/`List`/`String`/`Number`/`Boolean`/`null`; Jackson types never appear in public signatures.
- **Data model**: immutable records with snake_case JSON names; null fields are omitted on output.
- **Client behavior**: tool names are `manual.tool`; manual names are normalized by replacing non-word (Unicode) characters with `_`; `allowed_communication_protocols` defaults to the manual's own protocol; registration rolls back and closes protocols on failure.
- **Variable substitution**: `${VAR}` and `$VAR`, namespaced per manual (`weather_api` + `API_KEY` -> `weather__api_API_KEY`), looked up in config variables, then loaders, then environment variables. Strings containing `$ref` are not substituted.
- **Trust boundary (spec `docs/security.md`)**: only HTTPS/WSS or HTTP/WS to loopback; redirects are followed manually (`HttpClient.Redirect.NEVER`) and each hop is revalidated; credentials are never sent cross-origin; non-loopback manuals may not declare loopback tool URLs. CLI arguments are passed as environment variables, never interpolated into the command string.

Dependency rules enforced by ArchUnit: `utcp-core` does not depend on protocol modules; protocol modules use only `spi`, `data`, `exception`, `registry` of core (not `impl` or `client`); protocol modules do not depend on each other except on `utcp-openapi`; no package cycles.

## Reference implementation

The [Python SDK](https://github.com/universal-tool-calling-protocol/python-utcp) (MPL-2.0) is verification material only: compare test viewpoints and behavior outputs. Do not translate or copy its code or tests, and do not justify a design choice by "Python does it". Base decisions on the spec and idiomatic Java.

## Examples

`utcp-examples` calls the OpenWeatherMap free APIs (current weather, 5-day forecast, direct and reverse geocoding) via UTCP manual, OpenAPI conversion, CLI, and MCP. Automated tests run against a local stub server; real API calls need a user-supplied key (`openweather_API_KEY` in `.env`, never committed) and the user's permission.
