# java-utcp 設計書

UTCP（Universal Tool Calling Protocol）のクライアントライブラリーを Java で実装するための設計を示す。
設計の根拠は UTCP の仕様と、Java のライブラリーとしてあるべき形に置く。
Python SDK（python-utcp）は、この設計と実装が仕様どおりに動くかを確かめる検証の材料として使う。
あわせて、ライブラリーの使い方を示すサンプル実装を同じリポジトリーに置く。

## 決定事項

| 項目 | 決定内容 |
| --- | --- |
| 対象とする Java の版 | 21 以上。同期 API を基本にし、並行処理は仮想スレッドで実現する |
| ビルドツール | Maven のマルチモジュール構成 |
| groupId と基底パッケージ名 | どちらも `io.nncdevel.utcp` |
| 範囲 | 仕様で定義されたプロトコルをすべて実装する |
| 範囲外 | GraphQL（仕様にプロトコルの定義がない）、埋め込みベクトル検索 |
| サンプル実装 | OpenWeatherMap の API を呼び出す利用例を `utcp-examples` に作る |
| 検証ハーネス | 書式、静的解析、テスト、アーキテクチャテスト、網羅率、SonarQube をローカルで実行できるようにする |
| クライアント設定ファイル | 拡張子で JSON と YAML を切り替えて読む |
| プラグインの読み込み | Java 標準の `java.util.ServiceLoader` |
| JSON 処理 | Jackson 3。公開 API には Jackson の型を出さない |
| ライセンス | MIT（「ライセンス」を参照） |

## 資料の使い分け

| 資料 | 版 | 使い方 |
| --- | --- | --- |
| [utcp-specification](https://github.com/universal-tool-calling-protocol/utcp-specification) の仕様文書（`docs/` の本文） | コミット `4a9ed93`（2026-09-16）、文書の版 1.1 | 設計の根拠。プロトコルの種類、振る舞い、安全対策の規則を決める |
| 同リポジトリーの API リファレンス（`docs/api/`） | 同上 | 仕様文書に書かれていないデータ項目、既定値、型名を決める根拠 |
| [python-utcp](https://github.com/universal-tool-calling-protocol/python-utcp) | コミット `bb8e2f6`（2026-10-25）、`utcp` 1.2.0 | 検証の材料。JSON の相互運用、振る舞いの照合、テスト観点の洗い出しに使う |
| [MCP Java SDK](https://java.sdk.modelcontextprotocol.io/latest-snapshot/) | latest-snapshot の文書 | MCP プロトコルの実装に使うライブラリーの資料 |
| [Jackson 3 移行ガイド](https://github.com/FasterXML/jackson/blob/main/jackson3/MIGRATING_TO_JACKSON_3.md) | 3.0 | JSON ライブラリーの資料 |
| [OpenWeatherMap の API 文書](https://openweathermap.org/api)（[現在の天気](https://openweathermap.org/current)、[5日間予報](https://openweathermap.org/forecast5)、[ジオコーディング](https://openweathermap.org/api/geocoding-api)、[料金](https://openweathermap.org/price)） | 2026-12-09 に閲覧 | サンプルが呼び出す API の資料 |

仕様文書と API リファレンスが食い違う箇所の扱いは、「仕様の記載が食い違う箇所の判断」に記載する。

## 全体構成

### モジュール構成

コアとプロトコルごとのモジュールに分け、利用者が必要なプロトコルだけを依存に加えられるようにする。
プロトコルを増やすときも、コアを変えずにモジュールを足すだけで済む。

| モジュール | 内容 |
| --- | --- |
| `utcp-core` | データモデル、プラグイン登録、変数置換、ツールリポジトリー、検索、後処理、`UtcpClient` |
| `utcp-openapi` | OpenAPI 2.0/3.0/3.1 から UTCP マニュアルへの変換 |
| `utcp-http` | `http`、`sse`、`streamable_http` の3プロトコルと URL 検証 |
| `utcp-text` | `text` プロトコル（文字列で渡したマニュアルを読む） |
| `utcp-file` | `file` プロトコル（ファイルのマニュアルを読む） |
| `utcp-cli` | `cli` プロトコル |
| `utcp-mcp` | `mcp` プロトコル |
| `utcp-websocket` | `websocket` プロトコル |
| `utcp-socket` | `tcp`、`udp` プロトコル |
| `utcp-examples` | OpenWeatherMap を呼び出す利用側のサンプル実装と、テスト用のスタブサーバー |
| `utcp-architecture-tests` | 各モジュールのアーキテクチャテストが読み込む ArchUnit の規則（「検証ハーネス」を参照） |

OpenAPI 変換は HTTP、text、file の3つが使うため、独立したモジュールにする。
こうすると、text と file を使うだけの利用者が HTTP クライアントを依存に抱えずに済む。
`utcp-examples` と `utcp-architecture-tests` は Maven リポジトリーへ公開しない。

```mermaid
graph TD
  core[utcp-core]
  openapi[utcp-openapi] --> core
  http[utcp-http] --> openapi
  text[utcp-text] --> openapi
  file[utcp-file] --> openapi
  cli[utcp-cli] --> core
  mcp[utcp-mcp] --> core
  ws[utcp-websocket] --> core
  sock[utcp-socket] --> core
  ex[utcp-examples] --> http
  ex --> text
  ex --> file
  ex --> cli
  ex --> mcp
```

### パッケージ構成（`utcp-core`）

| パッケージ | 主なクラス |
| --- | --- |
| `io.nncdevel.utcp` | `Utcp`（クライアントを生成する入口） |
| `io.nncdevel.utcp.data` | `CallTemplate`、`Tool`、`JsonSchema`、`UtcpManual`、`RegisterManualResult`、`UtcpClientConfig`、`UtcpVersion` |
| `io.nncdevel.utcp.data.auth` | `Auth`、`ApiKeyAuth`、`BasicAuth`、`OAuth2Auth` |
| `io.nncdevel.utcp.data.variable` | `VariableLoader`、`DotEnvVariableLoader` |
| `io.nncdevel.utcp.spi` | `CommunicationProtocol`、`ConcurrentToolRepository`、`ToolSearchStrategy`、`ToolPostProcessor`、`VariableSubstitutor` |
| `io.nncdevel.utcp.registry` | `UtcpRegistry`（型名から実装を引く登録簿）、`UtcpPlugin`、`Serializer`、`MapReader`、`ComponentFactory` |
| `io.nncdevel.utcp.impl` | `UtcpClientImpl`、`InMemToolRepository`、`TagAndDescriptionWordMatchStrategy`、`FilterDictPostProcessor`、`LimitStringsPostProcessor`、`DefaultVariableSubstitutor`、`CorePlugin` |
| `io.nncdevel.utcp.client` | `UtcpClient`、`ToolStream` |
| `io.nncdevel.utcp.json` | `JsonCodec`（JSON と YAML を `Map` や `List` で読み書きするインターフェイス）、`JacksonJsonCodec`（既定の実装） |
| `io.nncdevel.utcp.exception` | `UtcpSerializerValidationException`、`UtcpVariableNotFoundException`、`UtcpProtocolCloseException` |

プラグインのパッケージは `io.nncdevel.utcp.http`、`io.nncdevel.utcp.mcp` のようにプロトコル名を付ける。
`spi` パッケージは、利用者が独自のプロトコルや検索戦略を作るときに実装するインターフェイスを集めたものである。

パッケージの間に循環依存を作らないよう、依存の向きを次のように固定する。

| パッケージ | 依存してよい先 |
| --- | --- |
| `exception` | なし |
| `data`（`data.auth`、`data.variable` を含む） | `exception` |
| `client` | `data` |
| `spi` | `client`、`data` |
| `registry` | `spi`、`data`、`exception` |
| `json` | `exception` |
| `impl` | コアのすべて |
| ルートの `Utcp` | `impl`、`client`、`registry` |

`CommunicationProtocol` は呼び出し元の `UtcpClient` を引数に取り、クライアントの実装は `CommunicationProtocol` を使う。
そのため、クライアントのインターフェイス（`client`）と実装（`impl`）を別のパッケージに分け、生成の入口はルートの `Utcp` に置く。
同じ理由で、プラグインが登録簿に型を登録するための `UtcpPlugin` と `Serializer` は `registry` に置く。

## 中核の設計

### データモデル

データモデルはイミュータブルな `record` で表す。
複数のスレッドからツール定義を読んでも、コピーやロックなしで安全に共有できる。
ツール名に接頭辞を付けるなど値を変える処理は、`withName(...)` のように新しいインスタンスを返すメソッドで行う。

| 型 | 主な項目 | 備考 |
| --- | --- | --- |
| `CallTemplate`（インターフェイス） | `name`、`call_template_type`、`auth`、`allowed_communication_protocols` | `name` を省略した場合は UUID の16進文字列を入れる |
| `Tool` | `name`、`description`、`inputs`、`outputs`、`tags`、`average_response_size`、`tool_call_template` | |
| `JsonSchema` | `$schema`、`$id`、`type`、`properties`、`items`、`required`、`enum` など20項目 | JSON Schema には定義しきれない項目があるため、定義外の項目もそのまま保持する |
| `UtcpManual` | `utcp_version`、`manual_version`、`tools` | |
| `UtcpClientConfig` | `variables`、`load_variables_from`、`tool_repository`、`tool_search_strategy`、`post_processing`、`manual_call_templates` | |

JSON の項目名は仕様どおりスネークケースにする。
`call_template_type`、`auth_type`、`variable_loader_type`、`tool_repository_type`、`tool_search_strategy_type`、`tool_post_processor_type` の値で具体的な型が決まる。
型はプラグインで増えるため、Jackson の `@JsonSubTypes` で固定せず、仕様の `Serializer`（`validate_dict` と `to_dict`）に当たる `Serializer` インターフェイスを型名ごとに `UtcpRegistry` へ登録して変換する。
JSON と YAML の構文解析だけを Jackson で行い、`Map` とデータモデルの変換は `Serializer` が受け持つ。
データモデルに Jackson の注釈を付けずに済み、検証エラーの位置（`manual_call_templates[0].auth.api_key` など）を利用者に示せる。
構文解析は `JsonCodec` インターフェイスの裏に置き、`UtcpRegistry` が保持する実装を各プロトコルにコンストラクターで渡す。
static な共有インスタンスにしない理由は2つある。
1つは、外部から取得する信頼できないマニュアルを解析するため、入れ子の深さや文字列長の上限を利用者が設定できるようにすること、もう1つはテストで差し替えられるようにすることである。

HTTP を使うプロトコル（http、sse、streamable_http、HTTP 経由の mcp、websocket）は、`UtcpRegistry` が保持する `HttpClientFactory` から `java.net.http.HttpClient` を作る。
利用者はこの部品で、プロキシ（`ProxySelector`）、プロキシ認証（`Authenticator`）、接続タイムアウトを1か所で設定できる。
既定の実装はプロキシを明示しないため、JDK の既定の `ProxySelector` が使われ、`https.proxyHost` などの標準のシステムプロパティに従う（JDK の `HttpClient.Builder#proxy` の Javadoc で確認した）。
リダイレクトを自動でたどらない設定などの安全対策は、各プロトコルが組み立て時に加え、利用者の設定で外せないようにする。
登録簿には差し替えられる部品が2つあるため、`UtcpRegistry.builder()` で組み立てる。

ツールリポジトリー、検索戦略、後処理の設定は、プラグインが型を増やすため、`UtcpClientConfig` には JSON オブジェクトのまま持ち、クライアントの生成時に登録簿の `ComponentFactory` で実体を作る。

出力時は値が `null` の項目を省く。
仕様上、省略と `null` は同じ意味になり、出力が短く読みやすくなる。

### プラグイン登録

プラグインは Java 標準の `ServiceLoader` で読み込む。
プラグインの JAR をクラスパスに置くだけで、利用者のコードを変えずにプロトコルが使えるようになる。

- 登録先はグローバル変数ではなく `UtcpRegistry` のインスタンスにする。
  テストごとに別の登録簿を使えるようにするためである
- `UtcpRegistry.defaultRegistry()` は初回呼び出し時に `ServiceLoader<UtcpPlugin>` で全プラグインを読み込む
- 各プラグインは `UtcpPlugin#register(UtcpRegistry)` で自分の型を登録する
- 登録対象は、認証、変数ローダー、コールテンプレート、通信プロトコル、通信プロトコルのファクトリー、ツールリポジトリー、検索戦略、後処理の8種類とする
- 同じ型名の再登録は既定で拒否し、上書きを明示した場合だけ置き換える。
  別々のプラグインが同じ型名を登録したとき、黙って片方が消えるのを防ぐためである

通信プロトコルには、共有インスタンスとファクトリーの2つの登録方法を用意する。
接続やプロセスを抱えるプロトコル（MCP、WebSocket）はファクトリーで登録し、クライアントごとに生成して、クライアントを閉じるときに一緒に閉じる。
HTTP 系は OAuth2 トークンのキャッシュ以外に状態を持たないため、共有インスタンスとする。

### API の形（同期 API）

次の3案を比べ、案1を採用した。

| 案 | 信頼性 | 正しさの確保 | 利用者の手間 |
| --- | --- | --- | --- |
| 1. 同期 API と仮想スレッド | 例外とスタックトレースが素直に追える | 逐次処理として読めるため検証しやすい | 少ない |
| 2. `CompletableFuture` を返す API | 例外がラップされ、追いにくい | 合成の誤りが起きやすい | 中程度 |
| 3. Reactor などのリアクティブ API | 依存ライブラリーが増える | 学習が必要 | 多い |

案1は Java 21 の仮想スレッドを前提にする。
ブロックする呼び出しでもスレッドを使い潰さないため、同期 API のまま多数のツール呼び出しを並行に扱える。
複数マニュアルの並行登録は、仮想スレッドの `ExecutorService` で行う。
MCP Java SDK も同期クライアント `McpSyncClient` を提供しているため、案1と組み合わせやすい。

主要インターフェイスは次の形にする。

```java
public final class Utcp {
    public static UtcpClient createClient(Path rootDir, UtcpClientConfig config);
    public static UtcpClient createClient(Path rootDir, UtcpClientConfig config, UtcpRegistry registry);
    public static UtcpClient createClient(Path rootDir, Path configFile);
}

public interface UtcpClient extends AutoCloseable {
    UtcpClientConfig config();
    Path rootDir();
    RegisterManualResult registerManual(CallTemplate manualCallTemplate);
    List<RegisterManualResult> registerManuals(List<CallTemplate> manualCallTemplates);
    boolean deregisterManual(String manualName);
    Object callTool(String toolName, Map<String, Object> toolArgs);
    ToolStream callToolStreaming(String toolName, Map<String, Object> toolArgs);
    List<Tool> searchTools(String query, int limit, List<String> anyOfTagsRequired);
    List<String> getRequiredVariablesForManualAndTools(CallTemplate manualCallTemplate);
    List<String> getRequiredVariablesForRegisteredTool(String toolName);
    void close();
}

public interface CommunicationProtocol extends AutoCloseable {
    RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate);
    void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate);
    Object callTool(UtcpClient caller, String toolName, Map<String, Object> toolArgs, CallTemplate toolCallTemplate);
    ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, Object> toolArgs, CallTemplate toolCallTemplate);
    default void close() {}
}
```

`ToolStream` は `Iterator<Object>` と `AutoCloseable` を兼ねる型で、ストリーミングの結果を1件ずつ返す。
`ToolStream` は1つのスレッドから使う。読み取りを止めたいときは、読み取っているスレッドを割り込む。別のスレッドから `close()` すると、ブロック中の読み取りが終わるまで待つことがある。
途中で読むのをやめた場合も、`close()` で接続を解放できる。

ツールの引数と戻り値は `Map`、`List`、`String`、`Number`、`Boolean`、`null` の組み合わせで表す。
ただし、streamable_http がバイナリの応答を返すときは、チャンクやその連結を `byte[]` で返す。JSON の値に直せないデータを文字列に変えて壊さないためである。
公開 API に Jackson の `JsonNode` を出すと、利用者が Jackson の版に縛られるためである。

### クライアントの処理

| 処理 | 振る舞い |
| --- | --- |
| 設定の読み込み | `Map`、`UtcpClientConfig`、ファイルパスを受け付ける。ファイルは拡張子が `.yaml` か `.yml` なら YAML、それ以外は JSON として読む |
| マニュアル名の正規化 | Unicode の文字・数字・`_` 以外を `_` に置き換える（結合記号などは置き換える側に入る）。マニュアル名は変数の名前空間に使われるため、他の実装と同じ規則にして、同じ設定ファイルと環境変数を共用できるようにする |
| マニュアル登録 | 同名のマニュアルがあれば拒否する。コールテンプレートの変数を置換してからプロトコルに登録を依頼する |
| ツール名 | `マニュアル名.ツール名` の形にそろえ、マニュアルをまたいで名前が衝突しないようにする |
| 許可プロトコルの判定 | 仕様 1.1 の規則に従う。`allowed_communication_protocols` が未指定か空なら、マニュアル自身のプロトコルだけを許可する。許可外のツールは登録時に警告を出して除外し、呼び出し時は例外にする |
| ツール呼び出し | ツールのコールテンプレートの変数を置換し、許可プロトコルを確認してから呼ぶ。結果には設定順に後処理をかける |
| 生成時の失敗 | 一括登録の途中で失敗したら、登録済みのマニュアルを解除し、生成したプロトコルを閉じてから例外を投げる。生成に失敗したクライアントが接続や子プロセスを残さないようにするためである |
| 閉じた後の呼び出し | クライアントを閉じた後の登録と呼び出しは `IllegalStateException` にする。閉じる処理と呼び出しが同時に起きたときは、呼び出しが閉じたプロトコルのエラーで失敗することがある。どちらの場合も呼び出しは失敗し、接続は残らない |

### 変数置換

`${VAR}` と `$VAR` の両方を置換する（変数名は英数字と `_` からなる）。
`$ref` を含む文字列は JSON Schema の参照とみなし、置換しない。

変数はマニュアルごとの名前空間で引く。
別々のマニュアルが同じ変数名を使っても、値が混ざらないようにするためである。
マニュアル名の `_` を `__` に置き換え、`_` と変数名をつなげたものがキーになる。
たとえばマニュアル `weather_api` の変数 `API_KEY` は `weather__api_API_KEY` で引く。

値を探す順序は次のとおりとする。

1. 設定の `variables`
2. `load_variables_from` に並べた変数ローダー（並び順）
3. 環境変数

どこにもなければ `UtcpVariableNotFoundException` を投げる。
環境変数が空文字で設定されていれば、その空文字を値として使う（設定されていることと値が空であることを区別する）。`$ref` を含む文字列を置換しない規則は、`$ref` の直後に名前の文字が続かない場合に限る（`$refresh_token` は変数として置換する）。
設定の `variables` やローダーから得た値は、そのまま使い、値の中の `$` を再び置換しない。パスワードなどに `$` が含まれても失敗しないようにするためである。
コールテンプレートの型は、変数を置換しないフィールドをシリアライザー（`Serializer#literalFieldPaths()`）で宣言できる。宣言したフィールドは、置換からも必要な変数の列挙からも外す。
cli は `commands[].command` を宣言する。コマンドには仕様の `$CMD_N_OUTPUT` やシェルの変数が入り、変数の値をスクリプトに埋め込むことはインジェクションの経路になるためである。設定値や秘密情報は `env_vars` で渡し、こちらは置換する。
`VariableSubstitutor` に除外の引数を足す案は既存の実装を壊すため、`CallTemplate` に宣言させる案は JSON の形を知っているのがシリアライザーであるため、採らなかった。
コールテンプレートを Map に直すときは値が null の項目を出力しないが、null そのものに意味がある項目は、シリアライザー（`Serializer#explicitNullFields()`）で宣言して残す。tcp と udp の `response_byte_format` は、null が「生のバイト列で返す」を意味するため宣言する。すべての null を残す案は、既存のシリアライザーの出力が変わるため採らなかった。

マニュアルの登録は次のように扱う。

- マニュアル名は、Unicode の文字・数字・`_` 以外を `_` に置き換えて正規化する。判定は core の `spi` に1つだけ置き、OpenAPI の変換も同じ判定を使う。解除するときも同じ正規化をしてから探す。
- `registerManuals` は、取得や変換で例外が起きたマニュアルを、失敗の結果として返す。
- クライアント生成時の失敗の結果は警告ログに残し、生成は続ける。生成中に例外が起きたときは、登録済みのマニュアルを解除し、作ったプロトコルを閉じてから最初の例外を投げ直す。後片付けで起きた例外は suppressed に付ける。
- `any_of_tags_required` が空のリストのときは、タグで絞り込まない。

### 通信の安全対策

仕様の「Client-Enforced Trust Boundary」（`docs/security.md`）は、設定にかかわらずクライアントが守る規則として定められている。
HTTP 系、MCP、WebSocket のすべてで次を実装する。

- 接続先は HTTPS／WSS か、ループバックアドレスへの HTTP／WS だけを許可する
- リダイレクトは1段ごとに同じ規則で検証し、別オリジンへ認証情報（認証ヘッダー、Cookie、クエリーのキー、本文）を送らない
- ループバック以外から取得したマニュアルや OpenAPI 仕様が、ループバックのツール URL を宣言することを禁止する
- ループバック以外から取得したマニュアルのツールは、変数を置換した後の接続先（`url`、`*_url`、tcp と udp の `host`）がループバックなら、送る前に拒否する
- OAuth2 トークンは、トークン URL、クライアント ID、シークレットのダイジェスト（SHA-256）、スコープの組でキャッシュする

リダイレクトを1段ずつ検証するため、`java.net.http.HttpClient` の自動リダイレクトは無効（`Redirect.NEVER`）にし、ライブラリー側でたどる。
これらの部品（URL の検証、リダイレクトをたどるクライアント、ヘッダーの検証、OAuth2 トークンの取得）は utcp-core の `io.nncdevel.utcp.security` に置く。
HTTP 系、MCP、WebSocket の各モジュールが同じ規則を使う必要があり、プロトコルのモジュールどうしは依存しない決まりがあるためである（utcp-openapi に置く案と、依存の決まりを緩める案は採らなかった）。
マニュアルの取得元（リダイレクト後の最終 URL）は、プロトコルが `RegisterManualResult` で返し、クライアントがマニュアルごとに覚える。
呼び出しのたびに、変数を置換した後のコールテンプレートの接続先をクライアントが検査する。
登録の時点では変数が未展開のため、`http://${HOST}/x` の HOST がループバックに展開されると、登録の検査を通り抜けるためである。
引数のプレースホルダーでホストが決まる場合は、プロトコルが送る直前に、テンプレートがループバックを字面で宣言していることを確かめる。
プロトコルの呼び出しの引数を増やす案は、すべての実装を変える必要があり、マニュアルの JSON に取得元を書く案は外部に漏れるため、採らなかった。
OpenAPI の `auth_tools` は、仕様どおり、OpenAPI の文書で認証が要るとされた操作に、送り先のオリジンを問わず適用する。
仕様には `auth_tools` の送り先を限る規則がなく、独自の規則を足すと仕様どおりのマニュアルと振る舞いが変わるためである。
改変された仕様の `servers` によって認証情報が別のホストへ送られる懸念は、README の「Security considerations」に記載する。
OAuth2 のトークンの応答は、成功でも失敗でも 64 KiB までしか読まず、超えたら接続を閉じて失敗にする。
トークンの応答は小さな JSON であり、16 MiB の上限では大きすぎるためである。
トークンのキャッシュは 256 件までとし、取得に失敗した組、期限が切れた組、無効にした組は取り除く。満杯で空きができないときは、キャッシュせずに毎回取得する。
`HttpClientFactory` に渡すプロキシ用の `Authenticator` は、プロキシからの認証要求にだけ答えるように包む。接続先のサーバーの認証要求に答えると、別オリジンへ資格情報を送ってしまうためである。
CLI プロトコルは、ツールの引数をコマンド文字列に埋め込まず、環境変数として子プロセスに渡し、コマンドからは変数参照で読ませる。
引数の値がシェル構文として解釈されることを防ぐためである。
bash の算術を評価する位置（`$((`、`$[`、`((`、`[[`、`let`、配列の添字）にプレースホルダーがあるコマンドは拒否する。
bash は二重引用符で囲んだ変数でも、算術の中では値を式として評価し直すため、`a[$(cmd)]` のような値でコマンドが実行される。
`declare -i` で整数にした変数への代入も同じく評価されるが、整数にした場所と代入する場所が離れうるため、コマンドの文字列からは見分けられない。この場合は検出しない制限として Javadoc に記載する。
例外のメッセージに出す URL は `scheme://host:port` だけにし、パスは出さない。パスに API キーを入れる API があるためである。

## プロトコルの設計

### OpenAPI の変換

- operationId のない操作も、メソッドとパスから名前を作ってツールにする。`manual_version` には `info.version` を入れる。
- 変換したツールの名前が重なるとき（operationId どうし、メソッドとパスから作った名前どうし、その両方）は、変換を失敗にし、重なった2つの操作を示す。連番などで名前を変えると、ツールの名前が文書の並び順で変わるためである。
- path、query、header で同じ名前の引数があるときは、変換を失敗にする。名前を変えると、プレースホルダー、クエリー、ヘッダーの名前と合わなくなるためである。
- `$ref` を展開したあとのノード数は、1回の変換で合計 1,000,000 までとし、超えたら失敗にする。同じ定義を何度も参照する文書で、展開の大きさが指数的に増えることを防ぐためである。
- `$ref` の参照の連鎖は64段までとし、超えたら変換を失敗にする。長い連鎖で再帰が深くなりすぎることを防ぐためである。参照先をキャッシュしても、文書の並び順に関係なく段数を数える。
- cookie のパラメーターはツールの入力に含めない。http のコールテンプレートには引数を cookie で送る手段がなく、含めるとクエリーとして誤って送られるためである。cookie に置く API キーの認証は扱う。
- 認証の変数名は種類ごとに固定する（`${API_KEY}`、`${USERNAME}` と `${PASSWORD}`、`${CLIENT_ID}` と `${CLIENT_SECRET}`）。同じ種類のスキームが複数あるときだけ、スキーム名を後ろに付ける。ツールごとに別の変数を求めないためである。
- OAuth2 は client credentials フローだけを変換し、scope は操作の `security` が求めるものだけを付ける。ほかのフローは利用者の操作が必要なため、認証なしとして扱う。
- 変換は文書の中身だけを見る。ループバック以外から取得した文書がループバックの URL を宣言していないかの検査は、取得したオリジンを知っている http プロトコルのマニュアル取得が、変換後のツールの URL と `token_url` に対して行う。

### http、sse、streamable_http

仕様の `docs/protocols/http.md` と API リファレンスに従う。

- 引数は、パス、`body_field`、`header_fields` の順に振り分け、残りはメソッドにかかわらずクエリーに入れる。
- `body_field` の既定値は null とする。既定値を `body` にすると、OpenAPI から変換した `body` という名前のクエリーパラメーターが本文として送られてしまうためである。
- マニュアル取得で OpenAPI を自動で変換するのは http だけとする。sse と streamable_http は UTCP マニュアルだけを受け付ける。最上位に `openapi` か `swagger` があれば OpenAPI として扱い、それ以外は `tools` を持つ UTCP マニュアルとして検証する。関係のない JSON が、ツール0件のマニュアルとして黙って登録されることを防ぐためである。
- ループバックの宣言の検査は、リダイレクト後の最終 URL を基準に、ツールのコールテンプレートの `url` と `*_url` のすべてに対して行う。
- 401 を受けたら OAuth2 のトークンを捨てる。自動の再試行はしない。
- sse は、最初の接続に失敗したら例外にする。再接続は `Last-Event-ID` を付けて最大5回行い、本文のある呼び出しは再送しない。
- 応答の本文は 16 MiB（sse と file と同じ）までとし、超えたら例外にする。設定項目を増やさないため、値は変えられない。
- JSON とフォーム形式以外の media type に構造を持つ値を本文として渡したときは、送らずに例外にする。壊れた本文を送らないためである。文字列の本文はそのまま送る。
- 応答の本文は、Content-Type に charset があればそれに従い、なければ UTF-8 として読む。
- 16 MiB の上限は、呼び出し1回で集める応答の合計にもかける。ストリームで1件ずつ返す場合は、1件（NDJSON の1行、SSE の1イベント）ごとにかける。

### mcp、websocket、tcp、udp

- mcp の HTTP 接続は、SDK の `HttpClientStreamableHttpTransport` に `HttpClientFactory` の組み立て器を渡して作る。リダイレクトはたどらずに失敗にする。SDK は常に設定したエンドポイントへ送るため、機能は失われない。
- mcp の stdio の子プロセスには、親の環境変数をすべては渡さない。HOME、LOGNAME、PATH、SHELL、TERM、USER と、設定した `env` だけを渡す。
- mcp のセッションは「マニュアル名とサーバー名」ごとに1つ持ち、設定か認証情報が変わったら作り直す。ツール呼び出しは、サーバー側で実行済みの恐れがあるため再送しない。
- mcp は、登録したときに公開名ごとの呼び先（サーバー名と元のツール名）を記録し、呼び出しではその記録どおりに呼ぶ。別のサーバーのツールが同じ公開名になるときは、登録を失敗にする。公開名から呼び先を推定し直すと、名前に `.` を含むサーバーやツールで別のサーバーへ引数が届くためである。登録していない名前の呼び出しは拒否する。
- websocket は、JDK の `WebSocket` が自動でたどるリダイレクトを止め（`Redirect.NEVER`）、3xx の `Location` を1段ずつ検証してたどる。別オリジンへは認証情報を送らない。リダイレクト先は ws／wss に読み替え、フラグメントを捨てる。RFC 6455 が ws の URI にフラグメントを認めないためである。
- websocket のハンドシェイクが 401 で拒否されたら、キャッシュした OAuth2 のトークンを捨てて失敗にし、自動では再試行しない。http と同じ扱いである。
- websocket の `keep_alive` は、同じハンドシェイクの内容ごとに接続を共有し、同じ接続の呼び出しは1つずつ順に通す。WebSocket のメッセージには要求の ID がなく、応答を取り違えないためである。共有する接続は16本までとし、60秒使われなかった接続は閉じる。満杯なら最も長く使われていない接続を閉じ、すべて使用中ならその呼び出しだけの接続を開いて使い終えたら閉じる。失敗した接続はプールから外す。呼び出しごとにヘッダーの値が変わると内容の違う接続が増え続けるため、上限を設ける。
- websocket は、完全なメッセージを1件だけ先に受け取っておき、読み手が受け取るか捨てたときに次を要求する。組み立て中のメッセージは、テキストは 16 MiB 文字、バイナリーは 16 MiB バイトまでとし、超えたら接続を中断して失敗にする。呼び出し1回は1つのメッセージを返すので、これが応答全体の上限になる。udp の応答のデータグラムの合計も 16 MiB までとする。
- websocket と socket のプレースホルダーの置換と JSON のエスケープは、core の `spi` に1つだけ置いて共用する。インジェクションを防ぐ規則が片方だけ変わらないようにするためである。
- マニュアルの取得で `tool_call_template` のないツールに既定のテンプレートを補う処理は core の `registry` に、取得したマニュアルが宣言する URL の検査は core の `security` に、それぞれ1つだけ置いて各プロトコルが共用する。`spi` に置くと `spi` から `registry` への依存ができ、パッケージが循環するためである。
- websocket と tcp・udp の生のバイト列の応答は、Base64 の文字列で返す。不正な文字コードのバイトや、JSON を指定したのに JSON でない応答は例外にする。
- tcp の `timeout` は、接続・送信・受信を合わせた1つの期限とする。少しずつ送り続けるサーバーで呼び出しが終わらなくなることを防ぐためである。
- tcp は、`max_response_size` を固定長以外のすべての区切り方に適用し、途中で切れた応答は一部だけを返さず例外にする。udp は、指定した数のデータグラムが時間内にそろわなければ例外にする。
- tcp と udp のテンプレートの項目名は、仕様の API リファレンスに定義がないため、相互運用のために Python SDK の JSON の項目名に合わせる。tcp と udp の接続先には、仕様に定めがないため、URL のような制限をかけない。

### cli

- スクリプトが 0 以外で終了したときは、例外にせず、末尾の改行を除いた標準エラーの内容をツールの結果として返す。マニュアルの登録のときだけは、失敗の結果にする。
- 終了を待つ処理が正常に終わらなかったときは、理由を問わずプロセスとその子孫を止め、終了を待ってから例外にする。
- 子孫のプロセスは一定の間隔で調べるため、間隔の途中で生まれて親が終了したプロセスや、別のセッションに離れたプロセスは止められない。プロセスグループごと止めるには `ProcessBuilder` にない機能が要り、正常に終了したときに残るプロセスの扱いも仕様に定めがないため、制限として README に記載する。

### text、file

仕様の `docs/security.md` の「Text Protocol Security」に従う。

- file は、相対パスをルートディレクトリー基準で解決し、`toRealPath()` で `..` とシンボリックリンクを解決した実体がルートの実体の中にあるときだけ読む。外なら `UtcpSecurityException` で拒否する。絶対パスもルートの中なら認める。通常のファイル以外は拒否する。読むときは、ルートの `SecureDirectoryStream` から1階層ずつシンボリックリンクをたどらずに開き、確認してから読むまでの間にディレクトリーを差し替えられても外を読まないようにする。`SecureDirectoryStream` を提供しない環境（Windows の JDK、macOS の JDK 21 など。macOS の JDK 25 は提供する）では従来の方法で読み、競合が残ることを README に記載する。
- 読むファイルの大きさの上限は既定で 16 MiB とし、コンストラクターで変えられる。文字コードは UTF-8 として厳格に読み、不正なバイト列はエラーにする。
- マニュアルのファイルは、拡張子 `.json` を JSON、`.yaml` と `.yml` を YAML として読み、ほかの拡張子は失敗の結果にする。ツール呼び出しで返すファイルは拡張子を問わない。
- text の `content` は、JSON として読めなければ YAML として読む。OpenAPI かどうかは、最上位に `openapi` か `swagger` があるかで判定する。
- text と file のコールテンプレートは `auth` を持たない。値があれば検証エラーにし、`auth_tools` を使うよう案内する。
- `base_url` を指定すると、OpenAPI から変換したすべてのエンドポイントのベース URL を置き換える。file は `file:` の URL を変換の基準 URL として渡さない。相対のサーバー URL が呼べない `file:` の URL になるためである。

## サンプル実装

`utcp-examples` モジュールに、ライブラリーを利用する側のコードを置く。
どのサンプルも [OpenWeatherMap の API](https://openweathermap.org/api) を呼び出して天気を取得する。
同じ天気の取得を、UTCP のマニュアル、OpenAPI 変換、CLI、MCP の4通りで行い、プロトコルごとの違いを比べられるようにする。

### 使う API

OpenWeatherMap の Free プラン（毎分60回、毎月100万回まで）で使える API だけを使う。

| API | エンドポイント | 主なパラメーター |
| --- | --- | --- |
| 現在の天気 | `https://api.openweathermap.org/data/2.5/weather` | `lat`、`lon`、`units`、`lang`、`appid` |
| 5日間・3時間ごとの予報 | `https://api.openweathermap.org/data/2.5/forecast` | `lat`、`lon`、`units`、`cnt`、`lang`、`appid` |
| 地名から座標（ジオコーディング） | `https://api.openweathermap.org/geo/1.0/direct` | `q`、`limit`、`appid` |
| 座標から地名（逆ジオコーディング） | `https://api.openweathermap.org/geo/1.0/reverse` | `lat`、`lon`、`limit`、`appid` |

One Call API は支払い情報の登録が必要なため使わない。
都市名で天気を引く `q` パラメーターは、OpenWeatherMap が非推奨としているため使わず、ジオコーディングで座標に変えてから天気を引く。
ジオコーディングの公式文書は `http://` の URL を載せているが、仕様の安全対策の規則に従って `https://` で呼ぶ。
`https://` でも応答は返る。

### サンプルの構成

| 区分 | 内容 | 主に示す機能 |
| --- | --- | --- |
| UTCP マニュアルのサンプル | 上の4つの API を `http` のツールとして記述した UTCP マニュアルを用意し、`file` と `text` で読み込む。地名から座標を引き、その座標で天気と予報を取得する | `registerManual`、`searchTools`、`callTool`、`allowed_communication_protocols`、`api_key` 認証、変数置換、dotenv 変数ローダー、後処理 |
| OpenAPI 変換のサンプル | 4つの API を記述した OpenAPI 定義を用意し、`file` で読み込んでツールに変換して呼び出す | OpenAPI 変換 |
| CLI のサンプル | OpenWeatherMap を呼ぶ小さなコマンドを用意し、`cli` のマニュアルとして登録して呼び出す | `cli` |
| MCP のサンプル | OpenWeatherMap を呼ぶツールを持つ stdio の MCP サーバーを MCP Java SDK で作り、`mcp` のマニュアルとして登録して呼び出す | `mcp` |
| テスト用スタブ | OpenWeatherMap の4つの API と同じ形の応答を返すサーバーを、JDK 標準の HTTP サーバーでループバックに立てる | なし（自動テストの接続先） |

OpenWeatherMap は公式の OpenAPI 定義を公開していないため、OpenAPI 定義はサンプル用に自分で書く。
UTCP マニュアルは `file` と `text` で読み込み、ツールは `http` で呼ぶ。
マニュアルと異なるプロトコルのツールを使うため、`allowed_communication_protocols` に `http` を指定する例にもなる。

API キーは `${API_KEY}`、接続先は `${BASE_URL}` の変数でマニュアルに記載し、`.env` ファイルか環境変数で与える。
変数はマニュアル名の名前空間で引かれるため、マニュアル名を `openweather` にした場合、`.env` には `openweather_API_KEY` と `openweather_BASE_URL` を記載する。
`.env` はリポジトリーに入れない。

サンプルを動かすには OpenWeatherMap の無料 API キーが必要になる。
取得方法と `.env` への設定方法、各サンプルの実行方法は `utcp-examples/README.md`（英語）に記載する。

各サンプルは `main` メソッドで実行できる。
同じ処理を JUnit の動作確認テストからも呼び、接続先をテスト用スタブに向けて、API キーもネットワークもなしにビルドのたびに確かめる。
実際の OpenWeatherMap に接続して動かすのは、利用者が API キーを用意して `main` を実行したときだけとする。
CLI のサンプルは Unix 系の環境を前提にする。
SSE、streamable_http、WebSocket、TCP、UDP のサンプルは作らない。
OpenWeatherMap にこれらの方式の API がないためである。
これらのプロトコルは結合テストで確かめる。

- cli のサンプルが呼ぶコマンドは Java のプログラムにする。JDK 以外に依存せず、API キーがどのプロセスの引数にも出ず、テストの対象にできるためである（curl を使うシェルスクリプトは採らなかった）。API キーと接続先はツールの `env_vars` で渡す。
- マニュアルと OpenAPI の定義は `utcp-examples/openweather/` に置く。file プロトコルはルートディレクトリーの外を読めないため、サンプルはこのモジュールをルートとして実行する。
- OpenAPI のサンプルの接続先は、定義の `servers` で決まる。テストでは、`servers` をスタブに書き換えたコピーを読ませる。

## 検証ハーネス

実装の正しさを、人の目視に頼らずローカルで繰り返し確かめるための仕組みを用意する。

### 検査の構成

| 検査 | 道具 | 確かめること |
| --- | --- | --- |
| ビルド環境と依存 | Maven Wrapper、maven-enforcer-plugin、maven-dependency-plugin（`analyze-only`） | 全員が同じ Maven の版で動かすこと、Java と Maven の版、依存の版の収束、使っているのに宣言していない依存と宣言しているのに使っていない依存がないこと |
| 書式 | Spotless（Eclipse JDT のフォーマッター） | コードの書式がそろっていること。書式の設定はリポジトリーに置いた Eclipse のフォーマッター設定ファイル（XML）で決める。`spotless:apply` で自動整形できる |
| コンパイル時の静的解析 | Error Prone、NullAway | よくある誤りのパターンと、`null` の取り扱いの誤り。警告はビルドエラーにする |
| バイトコードの静的解析 | SpotBugs、Find Security Bugs | 不具合のパターンと、コマンド注入やサーバー側リクエスト偽造などの安全上の問題 |
| 規約 | Checkstyle | 書式以外の規約。命名と、private 以外のすべての型・メソッド・コンストラクターに Javadoc があること（オーバーライドは継承するため除く）、`@param`・`@return` の過不足、要約文の形式を検査する。書式は Spotless に任せ、重複する規則は無効にする |
| ネスト | PMD（`config/pmd-ruleset.xml`） | まとめられる if 文と、種類の違う文が入り混じった深いネスト |
| Javadoc の生成 | maven-javadoc-plugin（doclint をすべて有効） | Javadoc の HTML の誤り、参照切れ、タグの欠落。警告はビルドエラーにする |
| 単体テスト | JUnit 5、AssertJ（Surefire で実行） | クラス単位の振る舞い |
| 結合テスト | JUnit 5、ローカルで動かす本物のサーバー・プロセス・ファイル（Failsafe で実行） | 公開の入口からクライアントを作り、マニュアル登録からツール呼び出しの応答までの一連の処理。モックや手書きの代役を使わない。プロトコルのモジュールとサンプルのすべてに置く |
| アーキテクチャテスト | ArchUnit | 依存の向きと公開 API の規則（下表） |
| 網羅率 | JaCoCo | 単体テストと結合テストの網羅率を別々に測り、モジュールごとに行と分岐の下限を設け、下回ったらビルドを失敗させる。サンプル（utcp-examples）はライブラリーのコードではないため測らない |
| 総合的な品質 | SonarQube（ローカルの Docker） | 重複、複雑度、セキュリティーホットスポットを含む品質ゲートを通ること |
| 文書 | markdownlint-cli2 | リポジトリーのすべての Markdown の構文 |
| 綴り | cspell（設定は `cspell.json`） | コード、コメント、文書、設定ファイルの英単語の綴り。辞書に足すのは製品名などの正式名称と安定した識別子に限る |

静的解析は道具ごとに役割を分けた。
Error Prone はコンパイル中に誤りを止め、SpotBugs はコンパイル後のバイトコードを見て、Error Prone が扱わない不具合と安全上の問題を見つける。
PMD は Error Prone、SpotBugs、Checkstyle と検出範囲が重なるため、Checkstyle で書けないネストの規則（`CollapsibleIfStatements`、`CognitiveComplexity`）だけに使う。
網羅率の下限は、測った時点の値を 0.01% 単位で切り捨てた値にし、下がることを防ぐ。JDK 21 と 25、Linux と macOS とで値が違うときは、低いほうを使う。どの環境でも同じ下限でビルドが通るようにするためである。テストを足して網羅率が上がったら、下限も上げる。下限は各モジュールの `pom.xml` に置く。結合テストを持たないモジュール（utcp-core、utcp-openapi、utcp-architecture-tests）は、単体テストの下限だけを検査する。SonarQube には単体テストと結合テストの両方の報告を渡す。

### アーキテクチャテストの規則

規則は `utcp-architecture-tests` の main（パッケージ `io.nncdevel.utcp.architecture`）にまとめ、各モジュールが自分のテストから読み込んで実行する。
各モジュールはルートパッケージの直下に JUnit の通常のテスト `ArchitectureTest` を置き、`UtcpArchitecture.check("<ルートパッケージ>")` を呼ぶ。
`check` は、そのモジュールの本番のクラスだけを読み込んで全規則を検査し、違反を規則ごとにまとめて1つの `AssertionError` で報告する。
読み込むクラスが1つもないときも失敗させ、ルートパッケージの書き誤りで検査が空になるのを防ぐ。
ArchUnit を宣言するのは `utcp-architecture-tests` だけとし、ほかのモジュールは `utcp-architecture-tests` を test スコープで宣言するだけで、ArchUnit の型を使わない。
1つのモジュールに全モジュールを解析させる構成は、そのモジュールが全モジュールに依存するうえ、規則の違反がどのモジュールのビルドで出るかが変更したモジュールと一致しないため採らない。

モジュールをまたぐ規則は、依存する側のクラスを持つモジュールで検査する形に書く。
各モジュールは自分のクラスしか見ないため、対象が特定の種類のモジュールにしかない規則（プロトコルのモジュールの規則など）は、対象が空でも失敗させない。
対象が空でも失敗させない設定は規則ごとに付け、`archunit.properties` で全体を緩めることはしない。
規則の名前の変更などで検査対象が黙って空になるのを防ぐためである。

`utcp-core` のルートパッケージ `io.nncdevel.utcp` は規則のパッケージを含むため、`check` は `DoNotIncludeArchitectureRules` で規則のクラスを取り込まない。
`utcp-core` のテストが `utcp-architecture-tests` に依存するため、`utcp-architecture-tests` から `utcp-core` に依存するとモジュールが循環する。
そのため、規則は `SharedMutableState` やプロトコルのインターフェイスなどのコアの型を完全修飾名の文字列で指定し、`utcp-architecture-tests` はほかのモジュールに依存しない。
規則が違反を検出することは、`utcp-architecture-tests` のテストで検査用のクラスを使って確かめる。

| 規則 | 理由 |
| --- | --- |
| `utcp-core` はプロトコルのモジュールに依存しない | コアを変えずにプロトコルを足せる構成を保つ |
| プロトコルのモジュールは `utcp-core` の `spi`、`data`、`exception`、`registry`、`client`、`json`、`security`、`annotation` だけを使い、`impl` とルートパッケージ（`Utcp`）に依存しない | 実装の差し替えを妨げない |
| プロトコルのモジュールどうしは依存しない（`utcp-openapi` への依存を除く） | 利用者が必要なプロトコルだけを選べるようにする |
| 公開 API のシグネチャー（戻り値、引数、フィールドの型、`throws` 節）に Jackson の型（`tools.jackson`、`com.fasterxml.jackson`）を出さない（`.internal` パッケージを除く） | 利用者を Jackson の版に縛らない |
| パッケージ間に循環依存を作らない | 変更の影響範囲を追えるようにする |
| `utcp-examples` にはどのモジュールも依存しない | サンプルを公開物に混ぜない |
| 共有インスタンスの `final` でないフィールドと、コレクション・配列・`ThreadLocal`・atomic・ロック・キャッシュの型のフィールドには、`@SharedMutableState` を付ける。`reason` は空白だけにしない | 呼び出しやクライアントをまたいで状態が残ったり混ざったりするのを防ぐ。共有する状態は理由と安全の仕組みを記載したものだけを認める |
| `utcp-examples` 以外は `System.out` と `System.err` を使わない | ライブラリーの出力はロガーを通す。サンプルはコンソールのプログラムのため除く |
| `java.util.logging` と Joda-Time に依存しない | ログの仕組みと日時の型をそれぞれ1つにする |
| 本番のコードで正規表現を使わない。`java.util.regex` に依存せず、`String` の `matches`、`replaceAll`、`replaceFirst`、`split` と、`Scanner` の文字列でパターンを受け取るメソッドを呼ばない（テストのコードは除く） | 正規表現が正しいことはテストと網羅率では確かめられない。`Map` や `List` の `replaceAll` はパターンを受け取らないため対象外とする |
| ロガーのフィールドは `private static final` にする | ロガーはクラスごとに1つで、公開も再代入もしない |
| `*Helper` は、名前から `Helper` を除いたクラスと同じパッケージに置く | ヘルパーは1つのクラスに仕え、その隣に置く |
| `*Utils` は `final` にし、`static` メソッドだけを持ち、インスタンスのフィールドと変更できる `static` の状態を持たず、コンストラクターをすべて `private` にする | 状態を持たない関数の集まりに保つ |

共有インスタンスは、次の型の実装と、自分の型の `static` フィールドを持ち値の等価性（`equals`）を定義しないクラス（手書きのシングルトン）とする。

- 登録簿とそれが保持する部品（`UtcpRegistry`、`UtcpPlugin`、`Serializer`、`ComponentFactory`、`JsonCodec`、`HttpClientFactory`）。登録簿から作るすべてのクライアントが共有する
- `CommunicationProtocol`、`ConcurrentToolRepository`、`ToolSearchStrategy`、`ToolPostProcessor`、`VariableSubstitutor`。クライアントの並行する呼び出しが共有する。クライアントごとに作るプロトコル（MCP、WebSocket）も含む
- `UtcpClient` の実装。クライアント自身も並行する呼び出しが共有する

値の等価性を定義するクラス（`record` や `JsonSchema` など）は、空の値などの定数を `static` フィールドに持っても値として扱い、対象にしない。
DI のフレームワークを使わないため、フィールド注入を禁じる規則は採らない。

### 実行方法

| 用途 | コマンド | 内容 |
| --- | --- | --- |
| 通常の検証 | `./mvnw clean verify` | 書式、静的解析、規約、単体テスト、結合テスト、アーキテクチャテスト、網羅率の下限をまとめて検査する |
| 書式の修正 | `./mvnw spotless:apply` | 書式を自動で直す |
| SonarQube の解析 | `./mvnw clean verify -Psonar` | ローカルで起動した SonarQube に解析結果を送り、品質ゲートの結果を待って成否を返す |
| 文書の検査 | `markdownlint-cli2 "**/*.md" "#**/target/**"` | Markdown の構文を検査する |
| 綴りの検査 | `cspell --no-progress "**/*.{java,md,xml,yml,yaml,json,properties}"` | 英単語の綴りを検査する |

SonarQube は公式の Docker イメージ（Community Build）をローカルで起動して使う。
起動用の Compose ファイルをリポジトリーに置き、解析結果を外部のサービスへ送らない。
検証コマンドと、完了前に通すべき検査はリポジトリーの `CLAUDE.md` に記載し、コーディングエージェントが毎回同じ手順で検証できるようにする。
CI（GitHub Actions）では `./mvnw verify` と文書の検査を実行する。
ビルドは Markdown を読まないため、変更が Markdown だけのときは CI を実行しない。

各道具の版は親の POM で、Error Prone を動かすための JVM の起動オプションは `.mvn/jvm.config` で、SonarQube の Docker イメージのタグは `compose.yaml` で固定する。

## 採用する外部ライブラリー

| 用途 | ライブラリー | 採用理由 |
| --- | --- | --- |
| JSON | Jackson 3（`tools.jackson.core:jackson-databind`） | MCP Java SDK の標準構成が Jackson 3 を使うため、版をそろえられる。Jackson 3 は JDK 17 以上を要求し、Java 21 の前提を満たす |
| YAML | Jackson 3 の YAML 形式モジュール | 設定ファイル、OpenAPI 仕様、マニュアルの YAML 読み込みに使う |
| HTTP | JDK 標準の `java.net.http.HttpClient` | 追加の依存が不要で、リダイレクトを自前で制御できる |
| MCP | MCP Java SDK（`io.modelcontextprotocol.sdk:mcp`） | 公式 SDK で、stdio と Streamable HTTP の接続方式を備える |
| WebSocket | JDK 標準の `java.net.http.WebSocket` | 追加の依存が不要 |
| テスト | JUnit 5、AssertJ、JDK 標準の `com.sun.net.httpserver` | 外部サーバーなしで HTTP の結合テストができる |

検証ハーネスで使う道具は「検証ハーネス」に挙げた。

dotenv ファイルの読み込みは、`KEY=VALUE`、引用符、`export` 接頭辞、コメントを扱う小さなパーサーを自作する。
この程度の構文のために依存ライブラリーを増やさないためである。
各ライブラリーの版は、親の POM のプロパティーと `dependencyManagement` で固定する。

## テストと検証の方針

テストは仕様をもとに独自に書く。
Python SDK は、次の3つの使い方で検証に役立てる。

| 検証 | 内容 |
| --- | --- |
| テスト観点の照合 | Python SDK のテストが確認している観点（特に安全対策のテスト `test_redirect_security.py`、`test_remote_loopback_bypass.py`、`test_cli_security.py` など）を一覧にし、Java のテストに漏れがないかを照らし合わせる |
| 相互運用 | 仕様リポジトリーと Python SDK に含まれる JSON 例（`sample_tools.json`、`static/manuals/newsapi_manual.json` など）を Java で読み込み、書き出し、再度読み込んで同じ値になることを確認する |
| 振る舞いの照合 | OpenAPI 変換、変数置換、マニュアル名の正規化について、同じ入力を Python SDK に与えた結果を期待値として保存し、Java の結果と比べる。食い違いが見つかったら、仕様に照らしてどちらが正しいかを判断する |

テストの実行と品質の検査は「検証ハーネス」の仕組みで行う。

## 仕様の記載が食い違う箇所の判断

| 項目 | 仕様文書 | API リファレンス（`docs/api/`） | 判断と理由 |
| --- | --- | --- | --- |
| text プロトコルの項目 | `file_path` でファイルを読む（`docs/protocols/text.md`） | `content` で文字列を受け取る。ファイルは `file` プロトコルが扱う | API リファレンスに従う。文字列とファイルでプロトコルを分けると、text はファイルシステムに触れずに済み、役割が明確になる。`file_path` を渡された場合は、file プロトコルを案内するエラーにする |
| クライアント設定ファイルの形式 | YAML の例がある（`docs/implementation.md`） | 記載なし | JSON と YAML の両方を読む。仕様文書の例をそのまま使えるようにする |
| HTTP コールテンプレートの `verify_ssl`、`timeout` | 例に記載がある（`docs/security.md`） | 項目がない | 実装しない。`verify_ssl` を無効にできると、仕様が必須とする TLS の規則を設定で破れてしまう。`timeout` は単位の定義がなく、意味を決められない |
| `$VAR` 形式の変数 | `${VAR}` だけを説明している | `$` で始まる値も変数として扱うと書かれている（`api_key_auth.md`） | 両方を置換する。マニュアルは複数の実装で共有されるため、API リファレンスの書き方で作られたマニュアルも読めるようにする |
| `utcp_version` の既定値 | 例では `1.0.1` | 型が文字列とあるだけ | このライブラリーが対応する仕様の版を入れる。項目名のとおり、マニュアルが準拠する UTCP の版を表すためである |
| 定義されたプロトコル | http、cli、sse、streamable_http、text、mcp。GraphQL は `docs/index.md` の利点の表で名前が出るだけ | 加えて file、websocket、tcp、udp | 仕様文書か API リファレンスに定義があるものをすべて実装する。GraphQL はどちらにも定義がないため実装しない |

## ライセンス

本リポジトリーのライセンスは MIT とする。
参照先のライセンスは次のとおり。

| 参照先 | ライセンス |
| --- | --- |
| utcp-specification の仕様文書（本文、プロトコルの説明、コード例など） | Apache-2.0 |
| utcp-specification の `docs/api/` 以下 | MPL-2.0 |
| python-utcp | MPL-2.0 |

MIT を保つため、Python SDK のコードやテストは翻訳もコピーもせず、検証の材料としてだけ使う。
仕様文書のコード例をそのまま取り込む場合は、Apache-2.0 の条件（ライセンス文と著作権表示の保持）に従う。
