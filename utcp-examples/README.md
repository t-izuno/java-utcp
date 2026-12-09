# utcp-examples

Runnable samples that look up the weather with java-utcp and the free [OpenWeatherMap APIs](https://openweathermap.org/api).
Every sample does the same lookup (place name to coordinates, then the current weather and the 5 day / 3 hour forecast) through a different UTCP protocol, so you can compare them.

| Sample | Main class | What it shows |
| --- | --- | --- |
| Manual from a file | `io.nncdevel.utcp.examples.manual.FileManualSample` | Loads the UTCP manual `openweather/openweather-manual.json` through the `file` protocol and calls its `http` tools: `api_key` authentication, variable substitution, the dotenv variable loader, tool search, and post-processing |
| Manual from text | `io.nncdevel.utcp.examples.manual.TextManualSample` | Passes the same manual as a string through the `text` protocol |
| OpenAPI conversion | `io.nncdevel.utcp.examples.openapi.OpenApiSample` | Converts `openweather/openweather-openapi.yaml` into UTCP tools through the `file` protocol |
| CLI | `io.nncdevel.utcp.examples.cli.CliSample` | Registers a small command-line program through the `cli` protocol; tool arguments reach it as environment variables |
| MCP | `io.nncdevel.utcp.examples.mcp.McpSample` | Starts a stdio MCP server built with the MCP Java SDK and calls its tools through the `mcp` protocol |

Running a sample calls the real OpenWeatherMap API with your own API key.
The automated tests of this module run against a local stub server instead and need neither a key nor network access.

## Prerequisites

- JDK 21 or later
- The Maven Wrapper in the repository root (`./mvnw`); no separate Maven installation is needed
- A free OpenWeatherMap API key (see the next section)
- For the CLI sample only: a Unix-like system with `bash` on the `PATH`

## Get a free OpenWeatherMap API key

The samples use only APIs included in the free plan ("Free for everyone": 60 calls per minute, 1,000,000 calls per month), which covers the Current Weather API, the 3-hour Forecast (5 days), and the Geocoding API.
They do not use One Call, which requires payment details.

1. Open the [sign-up page](https://home.openweathermap.org/users/sign_up) and create an account.
   Confirm that you are 16 years old or over, and agree to the privacy policy and terms.
2. Verify your email address with the confirmation email that OpenWeatherMap sends.
3. Open the [API keys page](https://home.openweathermap.org/api_keys) of your account and copy your key.
   You can generate additional keys there; all keys of an account share the same limits.
4. Wait until the key is active.
   OpenWeatherMap activates keys automatically, which may take up to two hours after registration.
   Until then, requests fail with HTTP 401.

Sources (checked on 2026-12-09): [API key](https://openweathermap.org/appid), [Pricing](https://openweathermap.org/price), [FAQ](https://openweathermap.org/faq).

## Configure the key

Create the file `utcp-examples/.env` with your key and the base URL of the API:

```properties
openweather_API_KEY=your-api-key
openweather_BASE_URL=https://api.openweathermap.org
```

The file is listed in `.gitignore`; never commit it.

Every sample registers its manual under the name `openweather`, and UTCP looks up variables in the namespace of the manual, so the manuals' `${API_KEY}` and `${BASE_URL}` become `openweather_API_KEY` and `openweather_BASE_URL`.
Instead of the `.env` file, you can set both as environment variables.
The OpenAPI sample does not use `openweather_BASE_URL`, because it takes the server URL from the OpenAPI document.

## Build

The samples run with the `exec-maven-plugin`, which uses the installed library modules.
Install them once from the repository root, and again after you change the library:

```bash
./mvnw install
```

## Run the samples

Run each command in the repository root.
`-Dexec.args` sets the place to look up, as `City,CountryCode`; without it, the samples look up `Tokyo`.

Manual from a file:

```bash
./mvnw -q -pl utcp-examples exec:java \
    -Dexec.mainClass=io.nncdevel.utcp.examples.manual.FileManualSample -Dexec.args=London,GB
```

Manual from text:

```bash
./mvnw -q -pl utcp-examples exec:java \
    -Dexec.mainClass=io.nncdevel.utcp.examples.manual.TextManualSample -Dexec.args=London,GB
```

OpenAPI conversion:

```bash
./mvnw -q -pl utcp-examples exec:java \
    -Dexec.mainClass=io.nncdevel.utcp.examples.openapi.OpenApiSample -Dexec.args=London,GB
```

CLI:

```bash
./mvnw -q -pl utcp-examples exec:java \
    -Dexec.mainClass=io.nncdevel.utcp.examples.cli.CliSample -Dexec.args=London,GB
```

MCP:

```bash
./mvnw -q -pl utcp-examples exec:java \
    -Dexec.mainClass=io.nncdevel.utcp.examples.mcp.McpSample -Dexec.args=London,GB
```

Each sample prints the place with its coordinates, the current weather, and the forecast in 3-hour steps:

```text
London, GB (51.5085, -0.1257)
Now: broken clouds, 9.2 C, humidity 81%
2026-01-01 00:00:00 UTC: broken clouds, 7.2 C
2026-01-01 03:00:00 UTC: broken clouds, 7.7 C
```

## Troubleshooting

| Symptom | Cause and fix |
| --- | --- |
| `Variable 'openweather_API_KEY' is not defined in the config variables, the variable loaders, or the environment` (or the same for `openweather_BASE_URL`) | The variable is missing. Add it to `utcp-examples/.env` or set it as an environment variable |
| HTTP 401 from OpenWeatherMap | The key is missing, mistyped, or not yet active. Check the key on the API keys page, or wait up to two hours after registration |
| `Run the sample in the repository root or in the utcp-examples directory` | The sample did not find the `openweather` directory. Run the command in the repository root |

## Run the tests

The tests start a stub of the four OpenWeatherMap APIs on `127.0.0.1` and run every sample against it:

```bash
./mvnw clean verify -pl utcp-examples -am
```

## Let a local LLM call the tools

`io.nncdevel.utcp.examples.agent.OllamaAgentSample` lets a local LLM served by [Ollama](https://ollama.com) answer a weather question with the tools of the UTCP manual `openweather/openweather-manual.json`.
The tools are the manual's `http` tools, as in the file manual sample.
It shows how an application hands UTCP tools to a model (`ToolCallingAgent`):

- It searches the registered tools with the question (`searchTools`) and passes each tool's name, description, and `inputs` JSON schema to the Ollama [`/api/chat`](https://github.com/ollama/ollama/blob/main/docs/api.md) endpoint as a tool definition.
- While the model answers with `tool_calls`, it runs each call with `callTool` and sends the result back as a `tool` message, until the model gives a final answer.
- Tool names are passed unchanged: Ollama accepts names with a dot such as `openweather.current_weather`.

### Prerequisites for the LLM sample

- Ollama installed and running (`ollama serve`, or the desktop app), listening on `http://127.0.0.1:11434`
- A model that supports tool calling, pulled once; the default is `qwen3:14b`:

  ```bash
  ollama pull qwen3:14b
  ```

- The library modules installed (see [Build](#build))

### Run the LLM sample

Pass the question as the arguments; leave out apostrophes, which `exec.args` treats as quotes.
With `--stub` first, the tools call a local stub that knows only Tokyo, London, and New York, and no API key is needed:

```bash
./mvnw -q -pl utcp-examples exec:java \
    -Dexec.mainClass=io.nncdevel.utcp.examples.agent.OllamaAgentSample \
    -Dexec.args="--stub Will it rain in London tomorrow?"
```

Without `--stub`, the tools call the real OpenWeatherMap API with the key from `utcp-examples/.env`, like the other samples.
`OLLAMA_MODEL` selects another model, and `OLLAMA_BASE_URL` another Ollama server (`https`, or `http` to a loopback address only):

```bash
OLLAMA_MODEL=gpt-oss:20b ./mvnw -q -pl utcp-examples exec:java \
    -Dexec.mainClass=io.nncdevel.utcp.examples.agent.OllamaAgentSample \
    -Dexec.args="--stub 東京の今の天気は？"
```

The sample prints the tool calls and the answer:

```text
Model: qwen3:14b
Question: Will it rain in London tomorrow?
Tool call: openweather.direct_geocoding {q=London,GB, limit=1}
Tool call: openweather.forecast {cnt=8, lang=en, lat=51.5085, lon=-0.1257, units=metric}
Answer: ...
```
