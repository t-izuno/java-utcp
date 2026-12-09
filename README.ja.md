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

次の例は、HTTPで提供されるマニュアルを登録し、そのツールを検索して、1つを呼び出します。
`utcp-core`と`utcp-http`が必要です。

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
| すべての検証（書式、静的解析（Error Prone、NullAway、SpotBugs、Checkstyle）、Javadoc、単体テストと結合テスト、アーキテクチャーテスト、カバレッジの基準） | `./mvnw verify` |
| 書式を直す | `./mvnw spotless:apply` |
| 綴りの検査 | `cspell --no-progress "**/*.{java,md,xml,yml,yaml,json,properties}" ".github/**/*.yml"` |
| Markdownの検査 | `markdownlint-cli2 "docs/**/*.md" "**/README*.md" CLAUDE.md` |
| SonarQubeの品質ゲート | `docker compose up -d`のあと`SONAR_TOKEN=<token> ./mvnw verify -Psonar` |

SonarQubeは`compose.yaml`から`127.0.0.1:9000`で起動し、解析の結果は手元のマシンだけに残ります。
新しく起動したときは、SonarQubeの画面で解析用のトークンを作り、`SONAR_TOKEN`に渡してください。

## 参照している資料

| 資料 | 版 | 使い方 |
| --- | --- | --- |
| [UTCP の仕様](https://github.com/universal-tool-calling-protocol/utcp-specification)（`docs/`の仕様文書と`docs/api/`のAPIリファレンス） | 文書の版1.1、コミット[`4a9ed93`](https://github.com/universal-tool-calling-protocol/utcp-specification/tree/4a9ed936a863a1f5d13ad8ef1b2b8a9783d459d6)（2026-09-16） | 実装の根拠。プロトコル、振る舞い、データの項目、既定値、安全対策の規則を決める |
| Python SDKの[python-utcp](https://github.com/universal-tool-calling-protocol/python-utcp)（MPL-2.0） | コミット[`bb8e2f6`](https://github.com/universal-tool-calling-protocol/python-utcp/tree/bb8e2f6f6f78f4f773ff383a4e065523b0b1297a)（2026-10-25）、`utcp` 1.2.0 | 検証の材料に限って使う。JSONの相互運用のテストと振る舞いの照合に使い、コードは複製も翻訳もしない |

## ライセンス

[MIT](LICENSE)
