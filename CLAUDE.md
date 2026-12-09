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
- `README.ja.md` is the Japanese translation of `README.md`; update both together.
- Everything else (README files, this file, Javadoc, code comments) is written in English.

## Commands

Always use the Maven Wrapper (`./mvnw`, Maven 3.9.15), never `mvn`. Maven runs on JDK 21 or later and compiles with `--release 21`. `.mvn/jvm.config` holds the JVM options Error Prone needs; do not remove them.

| Purpose | Command |
| --- | --- |
| Full verification: enforcer (Java/Maven versions, dependency convergence), `dependency:analyze` (undeclared/unused dependencies), Spotless, Error Prone + NullAway, PMD (nesting), Javadoc (Checkstyle + doclint), SpotBugs + Find Security Bugs, Checkstyle, unit tests (`*Test`), integration tests (`*IT`), ArchUnit, JaCoCo thresholds | `./mvnw verify` |
| Fix formatting (run before `./mvnw verify`) | `./mvnw spotless:apply` |
| One module and the modules it needs | `./mvnw verify -pl <module> -am` |
| Single unit test | `./mvnw test -pl <module> -am -Dtest=<Class>#<method> -Dsurefire.failIfNoSpecifiedTests=false` |
| Single integration test | `./mvnw verify -pl <module> -am -Dit.test=<Class> -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false` |
| SonarQube quality gate | `docker compose up -d`, then `SONAR_TOKEN=<token> ./mvnw verify -Psonar` |
| Spell check (config: `cspell.json`; test sources are excluded) | `cspell --no-progress "**/*.{java,md,xml,yml,yaml,json,properties}" ".github/**/*.yml"` |
| Markdown lint | `markdownlint-cli2 "docs/**/*.md" "**/README*.md" CLAUDE.md` |

Before reporting a task complete, run `./mvnw spotless:apply`, then `./mvnw verify`, `cspell` (0 issues), and `markdownlint-cli2` when Markdown changed. All must pass. Fix spelling in the source; add a word to `cspell.json` only when it is an official name or a stable identifier.
Every package has a `package-info.java` with a Javadoc stating its role and JSpecify `@NullMarked` (Checkstyle `JavadocPackage`). `@SuppressWarnings` is forbidden in main and test sources (Checkstyle); fix the cause instead. Do not use a means whose correctness tests and coverage cannot verify. Regular expressions are forbidden in main sources (ArchUnit: no `java.util.regex`, no `String.matches`/`replaceAll`/`replaceFirst`/`split`); write explicit character-scanning code with boundary tests. The conditional operator `?:` is forbidden in main sources (Checkstyle `AvoidInlineConditionals`; test sources may use it): line coverage cannot show which outcome ran, so write if/else, a switch expression, or `Objects.requireNonNullElse`. Nesting is limited (coding standards: flatten with early returns; three levels is the hard cap): Checkstyle `NestedIfDepth`/`NestedForDepth`/`NestedTryDepth` and PMD `CollapsibleIfStatements`/`CognitiveComplexity` (`config/pmd-ruleset.xml`) fail the build, in main and test sources. Compiler warnings fail the build (`-Werror`), and NullAway treats every type in `io.nncdevel.utcp` as non-null unless it is annotated with JSpecify `@Nullable`.
Line coverage must stay at or above 80% and branch coverage at or above 70% per module (`coverage.check.skip` turns the check off only for modules without library code).
Checkstyle requires Javadoc with complete `@param`/`@return` on every non-private type, method, and constructor in main sources (overrides inherit theirs), and `maven-javadoc-plugin` runs with doclint in `verify`; warnings fail the build.
Declare every functional dependency in the module that uses it, without a version; the parent POM manages the versions shared across modules (`dependencyManagement`, `pluginManagement`) and carries the test libraries every module uses (JUnit, AssertJ); a library used by one module only is managed in that module's `dependencyManagement`, with its version number in a parent property (e.g. ArchUnit in `utcp-architecture-tests`, `archunit.version`). Each module activates the harness plugins in its own `build/plugins`. SpotBugs exclusions live in `config/spotbugs-exclude.xml`, and every entry needs a reason.

SonarQube runs from `compose.yaml` on `127.0.0.1:9000` and keeps the results on this machine. On a fresh instance, create an analysis token in the UI (or `POST /api/user_tokens/generate`) and pass it as `SONAR_TOKEN`.

## Architecture

Multi-module Maven project: `utcp-core` plus one module per protocol family (`utcp-openapi`, `utcp-http`, `utcp-text`, `utcp-file`, `utcp-cli`, `utcp-mcp`, `utcp-websocket`, `utcp-socket`), `utcp-examples`, and `utcp-architecture-tests`. The last two are not published.

Key points that span several modules:

- **Plugin registration**: protocols, auth types, variable loaders, repositories, search strategies, and post-processors are registered into a `UtcpRegistry` instance by `UtcpPlugin` implementations found via `ServiceLoader` (`META-INF/services/io.nncdevel.utcp.registry.UtcpPlugin`). Jackson only parses JSON/YAML into maps behind the `JsonCodec` interface (default `JacksonJsonCodec`), which `UtcpRegistry.jsonCodec()` holds and plugins pass to protocol constructors; never create static mappers; each type has a `Serializer` (map <-> record) registered under its type name (`call_template_type`, `auth_type`, ...), and `MapReader` gives validated access with error paths. Repository, search strategy, and post-processor configs stay as raw maps in `UtcpClientConfig` and are instantiated through `ComponentFactory` when the client is created. Duplicate type names are rejected unless `replace` is true.
- **Package layout in utcp-core** (acyclic): `exception` <- `data` <- `client` <- `spi` <- `registry`; `impl` (incl. `UtcpClientImpl`, `CorePlugin`) may use everything; the entry point `io.nncdevel.utcp.Utcp` creates clients.
- **Protocol lifecycle**: stateless protocols (HTTP family) are shared instances; protocols holding connections or processes (MCP, WebSocket) are registered as factories, created per client, and closed with the client.
- **API style**: synchronous API on virtual threads. Streaming results use `ToolStream` (`Iterator` + `AutoCloseable`). Tool arguments and results are plain `Map`/`List`/`String`/`Number`/`Boolean`/`null`; Jackson types never appear in public signatures.
- **Data model**: immutable records with snake_case JSON names; null fields are omitted on output.
- **Client behavior**: tool names are `manual.tool`; manual names are normalized by replacing non-word (Unicode) characters with `_`; `allowed_communication_protocols` defaults to the manual's own protocol; registration rolls back and closes protocols on failure.
- **Variable substitution**: `${VAR}` and `$VAR`, namespaced per manual (`weather_api` + `API_KEY` -> `weather__api_API_KEY`), looked up in config variables, then loaders, then environment variables. Strings containing `$ref` are not substituted.
- **Trust boundary (spec `docs/security.md`)**: only HTTPS/WSS or HTTP/WS to loopback; redirects are followed manually (`HttpClient.Redirect.NEVER`) and each hop is revalidated; credentials are never sent cross-origin; non-loopback manuals may not declare loopback tool URLs. CLI arguments are passed as environment variables, never interpolated into the command string.

Architecture tests: the ArchUnit rules live in the main sources of `utcp-architecture-tests` (`io.nncdevel.utcp.architecture`), which depends on no other utcp module because core's tests depend on it; core types are named by fully qualified strings. Only `utcp-architecture-tests` declares ArchUnit. Every module with main code declares `utcp-architecture-tests` in test scope (never ArchUnit) and has a plain JUnit `ArchitectureTest` directly under its root package that calls `UtcpArchitecture.check("<root package>")`; it imports only that module's production classes (never the rules classes), fails when there are none, and reports all violations grouped by rule, so cross-module rules are checked from the depending side. Rules: `utcp-core` does not depend on protocol modules; protocol modules use only `spi`, `data`, `exception`, `registry`, `client`, `json`, `security`, `annotation` of core (not `impl` or the root `Utcp`); protocol modules do not depend on each other except on `utcp-openapi`; nothing depends on `utcp-examples`; no package cycles; no Jackson types in public signatures outside `.internal` packages; shared instances (client, registry, plugins, serializers, factories, codec, protocols, repositories, strategies, post-processors, the variable substitutor, hand-written singletons) have no non-final or collection/array/atomic/lock/cache fields unless annotated `@SharedMutableState` with a non-blank reason; no `System.out`/`System.err` outside the examples, no `java.util.logging`, no Joda-Time; no regular expressions in main code (`java.util.regex`, `String#matches`/`replaceAll`/`replaceFirst`/`split`, `Scanner` string patterns); loggers are `private static final`; `*Helper` sits next to its class; `*Utils` is final, static-only, stateless, with private constructors. Rules that only some modules can satisfy allow an empty subject per rule; do not set `archRule.failOnEmptyShould=false` globally.

## Reference implementation

The [Python SDK](https://github.com/universal-tool-calling-protocol/python-utcp) (MPL-2.0) is verification material only: compare test viewpoints and behavior outputs. Do not translate or copy its code or tests, and do not justify a design choice by "Python does it". Base decisions on the spec and idiomatic Java.

## Examples

`utcp-examples` calls the OpenWeatherMap free APIs (current weather, 5-day forecast, direct and reverse geocoding) via UTCP manual, OpenAPI conversion, CLI, and MCP. Automated tests run against a local stub server; real API calls need a user-supplied key (`openweather_API_KEY` in `.env`, never committed) and the user's permission.
