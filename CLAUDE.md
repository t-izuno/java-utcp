# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Where to look

- `docs/design.md`: the design, authoritative for decisions and their reasons. If the code disagrees with it, report the divergence instead of silently aligning one to the other.
- `docs/devel/work/tasks/task.md`: the current plan and its workflow rules (status updates, dependencies); it exists only while a milestone is in progress. Read both before starting a task. Completed plans are in `docs/devel/work/tasks/done/task.<milestone>.md`.
- `README.md`: what the library is and how it is used; `utcp-examples/README.md`: the samples; `CONTRIBUTING.md`: building and verifying for developers.
- `config/`, `cspell.json`, and `utcp-architecture-tests`: the rules the build enforces (Checkstyle, PMD, SpotBugs exclusions, spelling, ArchUnit).

## Language of documents

`docs/design.md`, the task files under `docs/devel/work/tasks/`, and `README.ja.md` (the translation of `README.md`; update both together) are Japanese. Everything else is English.

## Commands

Use the Maven Wrapper (`./mvnw`), never `mvn`.

| Purpose | Command |
| --- | --- |
| Fix formatting | `./mvnw spotless:apply` |
| Full verification | `./mvnw clean verify` |
| One module | `./mvnw clean verify -pl <module> -am` |
| Single unit test | `./mvnw test -pl <module> -am -Dtest=<Class>#<method> -Dsurefire.failIfNoSpecifiedTests=false` |
| Single integration test | `./mvnw clean verify -pl <module> -am -Dit.test=<Class> -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false` |
| Spell check | `cspell --no-progress "**/*.{java,md,xml,yml,yaml,json,properties}" ".github/**/*.yml"` |
| Markdown lint | `markdownlint-cli2 "**/*.md" "#**/target/**"` |
| SonarQube | `docker compose up -d`, then `SONAR_TOKEN=<token> ./mvnw clean verify -Psonar` |

Before reporting a task complete, run `./mvnw spotless:apply`, then `./mvnw clean verify`, cspell, and markdownlint-cli2 when Markdown changed; all must pass.

## Rules the build does not check

- Fix the cause of a warning or violation; never suppress it. Fix spelling in the source; add a word to `cspell.json` only for an official name or a stable identifier. Every SpotBugs exclusion needs a reason.
- Do not use a means whose correctness tests and coverage cannot verify.
- Declare each dependency in the module that uses it, without a version. Versions shared by several modules are managed in the parent POM; a library used by one module only is managed in that module, with its version number as a parent property.
- The Python SDK is verification material only: never copy or translate it, and never justify a decision by it.
- Calling the real OpenWeatherMap API needs the user's key (`utcp-examples/.env`, never committed) and the user's permission.
