# Contributing

This document is for developers of java-utcp.
For using the library, see the [README](README.md).

## Build and verify

Building needs JDK 21 or later; the Maven Wrapper (`./mvnw`) downloads Maven itself.

| Purpose | Command |
| --- | --- |
| Full verification: formatting, static analysis (Error Prone, NullAway, SpotBugs, Checkstyle), Javadoc, unit and integration tests, architecture tests, and coverage thresholds | `./mvnw clean verify` |
| Fix formatting | `./mvnw spotless:apply` |
| Spell check | `cspell --no-progress "**/*.{java,md,xml,yml,yaml,json,properties}" ".github/**/*.yml"` |
| Markdown lint | `markdownlint-cli2 "**/*.md" "#**/target/**"` |
| SonarQube quality gate | `docker compose up -d`, then `SONAR_TOKEN=<token> ./mvnw clean verify -Psonar` |

SonarQube runs locally from `compose.yaml` on `127.0.0.1:9000`, and the analysis results stay on your machine.
On a fresh instance, create an analysis token in the SonarQube UI and pass it as `SONAR_TOKEN`.

## Modules for development

These modules are not published.

| Module | Contents |
| --- | --- |
| `utcp-architecture-tests` | ArchUnit rules shared by the architecture tests of every module |
| `utcp-examples` | A stub server for the tests of the samples, besides the samples themselves |

## References for development

| Source | Version | How this project uses it |
| --- | --- | --- |
| [python-utcp](https://github.com/universal-tool-calling-protocol/python-utcp), the Python SDK (MPL-2.0) | Commit [`bb8e2f6`](https://github.com/universal-tool-calling-protocol/python-utcp/tree/bb8e2f6f6f78f4f773ff383a4e065523b0b1297a) (2026-10-25), `utcp` 1.2.0 | Verification material only: JSON interoperability tests and behavior comparisons. No code is copied or translated from it |
