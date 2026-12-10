# java-utcp

[English](README.md)

[Universal Tool Calling Protocol（UTCP）](https://github.com/universal-tool-calling-protocol/utcp-specification)のバージョン1.1をJava 21で実装したライブラリーです。
UTCPは、AIエージェントが仲介のサーバーを置かずにAPIを直接呼ぶための公開の標準です。
ツールとその呼び方をUTCPのマニュアルに書いておくと、クライアントはそれぞれのツールが使うプロトコルで直接呼び出します。

java-utcpは、仮想スレッドで動く同期型のクライアントAPIを提供します。
仕様が定めるプロトコルはすべて実装しており、OpenAPIの文書をUTCPのツールに変換できます。

## 導入

このライブラリーは、まだMavenのリポジトリーに公開していません。
ソースからビルドし、手元のMavenリポジトリーにインストールしてください。

```bash
git clone https://github.com/t-izuno/java-utcp.git
cd java-utcp
./mvnw install
```

ビルドにはJDK 21以降が必要です。
MavenはMaven Wrapper（`./mvnw`）が自動で取得します。

インストールしたら、`utcp-core`と使うプロトコルのモジュールを、自分のプロジェクトの依存に加えます。
どのモジュールも、groupIdは`io.nncdevel.utcp`、バージョンは`0.1.0-SNAPSHOT`です。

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

プロトコルのモジュールは`ServiceLoader`で自分を登録します。
クラスパスに置くだけで、そのプロトコルを使えます。

## モジュール

| モジュール | 内容 |
| --- | --- |
| `utcp-core` | データモデル、プラグインの登録、変数の置換、ツールリポジトリー、ツールの検索、後処理、`UtcpClient` |
| `utcp-openapi` | OpenAPI 2.0、3.0、3.1の文書をUTCPのマニュアルに変換する機能 |
| `utcp-http` | `http`、`sse`、`streamable_http`の各プロトコルと、URLの検証 |
| `utcp-text` | `text`プロトコル（文字列で渡したマニュアルを読む） |
| `utcp-file` | `file`プロトコル（ファイルからマニュアルを読む） |
| `utcp-cli` | `cli`プロトコル |
| `utcp-mcp` | `mcp`プロトコル |
| `utcp-websocket` | `websocket`プロトコル |
| `utcp-socket` | `tcp`と`udp`の各プロトコル |
| `utcp-examples` | OpenWeatherMapのAPIを呼ぶサンプルと、そのテストで使うスタブのサーバー（公開しない） |
| `utcp-architecture-tests` | 各モジュールのアーキテクチャーテストが共通で使うArchUnitの規則（公開しない） |

## 使い方

UTCPを使うと、AIアプリケーションはAPIごとのコードを書かずにAPIを使えます。
APIに固有の情報は、APIの提供者が公開するマニュアルにあり、アプリケーションは登録するマニュアルを並べるだけです。
アプリケーションのコードは、登録したツールをLLMに渡し、LLMが求めたツールの呼び出しを名前で実行します。
別のAPIを使うときは、設定にそのマニュアルを足すだけで、コードは変わりません。

クライアントの設定（`utcp-config.yaml`）に、登録するマニュアルを並べます。

```yaml
variables:
  weather__api_API_KEY: your-api-key
manual_call_templates:
  - name: weather_api
    call_template_type: http
    http_method: GET
    url: https://api.example.com/utcp
```

アプリケーションのコードは、マニュアルの中身にかかわらず同じです。
`Model`は、使うLLMのクライアントを表します。この例には`utcp-core`と`utcp-http`が必要です。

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

実際のアプリケーションでは、ツールの結果をLLMに返し、LLMが答えを出すまで繰り返します。
この繰り返しを手元のLLMで動かす完全な例が、[Ollamaのサンプル](utcp-examples/README.md#let-a-local-llm-call-the-tools)です。
ほかのサンプルのように、LLMを使わずに`client.callTool(name, arguments)`を直接呼ぶこともできます。

使うときに知っておくことは次のとおりです。

- ツールの名前は、`weather_api.get_weather`のように`マニュアル名.ツール名`の形になる。
- マニュアルに書いた`${API_KEY}`などの変数は、マニュアルごとの名前空間で探す。
  マニュアル名の`_`を2つに重ねたものと変数名を、`_`でつないだ名前を使う。
  たとえば`weather_api`の`API_KEY`は`weather__api_API_KEY`となる。
  値は、設定の`variables`、変数ローダー（`.env`ファイルなど）、環境変数の順に探す。
- ツールの引数と結果は、`Map`、`List`、`String`、`Number`、`Boolean`、`null`だけでできた値である。
- クライアントの設定は、JSONかYAMLのファイルからも読める（`Utcp.createClient(rootDir, Path.of("utcp-config.yaml"))`）。

そのまま動かせるプログラムは、[サンプル](utcp-examples/README.md)（英語）を見てください。
無料のOpenWeatherMapのAPIを、UTCPのマニュアル、OpenAPIの変換、`cli`プロトコル、`mcp`プロトコルの4通りで呼び出します。

## 検証

| 目的 | コマンド |
| --- | --- |
| すべての検証（書式、静的解析（Error Prone、NullAway、SpotBugs、Checkstyle）、Javadoc、単体テストと結合テスト、アーキテクチャーテスト、カバレッジの基準） | `./mvnw clean verify` |
| 書式を直す | `./mvnw spotless:apply` |
| 綴りの検査 | `cspell --no-progress "**/*.{java,md,xml,yml,yaml,json,properties}" ".github/**/*.yml"` |
| Markdownの検査 | `markdownlint-cli2 "**/*.md" "#**/target/**"` |
| SonarQubeの品質ゲート | `docker compose up -d`のあと`SONAR_TOKEN=<token> ./mvnw clean verify -Psonar` |

SonarQubeは`compose.yaml`から`127.0.0.1:9000`で起動し、解析の結果は手元のマシンだけに残ります。
新しく起動したときは、SonarQubeの画面で解析用のトークンを作り、`SONAR_TOKEN`に渡してください。

## 安全上の注意

このライブラリーはUTCPの仕様に従います。
次の懸念は、仕様が許していること、または定めていないことから生じます。
自分で管理していない取得元のマニュアルを登録する前に確認してください。

- **`auth_tools`はOpenAPIの文書に従う。**
  仕様の定めどおり、OpenAPIの文書が認証を要するとした操作すべてに、`servers`の指す先を問わず適用する。
  リモートから取得した文書が改変されると、最初の要求で認証情報が別のHTTPSのホストへ送られうる。
  OpenAPIの文書は信頼できるオリジンからだけ登録するか、内容を確かめてから`file`プロトコルで登録する。
- **`cli`のツールが起動したプロセスは、タイムアウトのあとも残りうる。**
  タイムアウトでは、コマンドと、それまでに見つけた子孫のプロセスを止める。
  2回の確認の間に起動されて親を失ったプロセスや、別のセッションに移ったプロセスは見つけられない。
  Javaの`ProcessBuilder`では、コマンドを独立したプロセスグループで起動できないためである。
- **`cli`のコマンドでは`declare -i`を検出できない。**
  bashの算術の位置にあるプレースホルダーは拒否する。
  ただし、`declare -i`で宣言した変数への代入も算術として評価され、コマンドの文字列からは見分けられない。
  ツールの引数を整数の変数に代入しない。
- **`SecureDirectoryStream`のない環境の`file`は、ルートの外を読みうる。**
  JDKがこのクラスを提供しない環境では、ルートの確認と読み込みが別の処理になる。
  WindowsやmacOSのJDK 21が該当し、macOSのJDK 25は提供する。
  ルートの下のディレクトリーを差し替えられる別のプロセスがあると、ルートの外を読むことがある。

## 参照している資料

| 資料 | 版 | 使い方 |
| --- | --- | --- |
| [UTCP の仕様](https://github.com/universal-tool-calling-protocol/utcp-specification)（`docs/`の仕様文書と`docs/api/`のAPIリファレンス） | 文書の版1.1、コミット[`4a9ed93`](https://github.com/universal-tool-calling-protocol/utcp-specification/tree/4a9ed936a863a1f5d13ad8ef1b2b8a9783d459d6)（2026-09-16） | 実装の根拠。プロトコル、振る舞い、データの項目、既定値、安全対策の規則を決める |
| Python SDKの[python-utcp](https://github.com/universal-tool-calling-protocol/python-utcp)（MPL-2.0） | コミット[`bb8e2f6`](https://github.com/universal-tool-calling-protocol/python-utcp/tree/bb8e2f6f6f78f4f773ff383a4e065523b0b1297a)（2026-10-25）、`utcp` 1.2.0 | 検証の材料に限って使う。JSONの相互運用のテストと振る舞いの照合に使い、コードは複製も翻訳もしない |

## ライセンス

[MIT](LICENSE)
