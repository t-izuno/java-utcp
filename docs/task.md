---
title: java-utcp の実装
priority: high
created: 2026-12-09
owner: t-izuno
related:
  - docs/design.md
---

# TASKS

マイルストーン: M1
ゴール: UTCP 仕様で定義されたプロトコルをすべて Java で実装し、検証ハーネスで品質を確かめ、サンプル実装で利用方法を示す

## ワークフロールール

- タスク着手時にステータスを 🚧 に更新する
- 必要な検証をエージェント単独で完遂できた場合は ✅、人の確認が残る場合は 🧪 に更新し、
  未確認事項を明記する。判断がつかない場合は 🧪 に倒す
- 🧪 から ✅ への更新はユーザーのレビュー承認をもって行う
- DependsOn のタスクがすべて ✅ でないタスクには着手しない
- TASK-008 の完了後は、すべてのタスクで `./mvnw verify` を通すことを完了条件に含める
- `docs/design.md` と `docs/task.md` 以外の文書（README、CLAUDE.md、Javadoc、コード内のコメント）は英語で書く
- テストは仕様をもとに独自に書く。Python SDK のコードやテストは翻訳せず、テスト観点の照合と振る舞いの比較に使う
- 対応する Python SDK のテストがあるタスクは、その観点を Java のテストが網羅していることの確認を完了条件に含める

## ステータス表記ルール

| Status | 意味 |
| ---- | ----- |
| ⏳ | 未着手、TODO |
| 🚧 | 作業中、IN_PROGRESS |
| 🧪 | 確認待ち、REVIEW |
| ✅ | 完了、DONE |
| 🚫 | 中止、CANCELLED |

## タスク一覧

| ID | Status | Summary | DependsOn |
| --- | --- | --- | --- |
| TASK-001 | ✅ | Maven の親 POM と utcp-core モジュールを作成し、空のビルドとテストを通す | - |
| TASK-002 | ✅ | Spotless による書式の検査と自動整形を設定する | TASK-001 |
| TASK-003 | ✅ | Error Prone と NullAway を設定し、警告をビルドエラーにする | TASK-001 |
| TASK-004 | ✅ | SpotBugs・Find Security Bugs と Checkstyle の検査を設定する | TASK-001 |
| TASK-005 | ✅ | 単体テストと結合テストの実行、JaCoCo の網羅率の下限を設定する | TASK-001 |
| TASK-006 | ✅ | utcp-architecture-tests を作成し、コアの依存規則を ArchUnit で検査する | TASK-005 |
| TASK-007 | ✅ | ローカルの SonarQube を起動する Compose ファイルと解析用プロファイルを作成する | TASK-005 |
| TASK-008 | ✅ | CLAUDE.md に検証コマンドと完了前に通す検査を記載する | TASK-002,TASK-003,TASK-004,TASK-006,TASK-007 |
| TASK-009 | 🧪 | GitHub Actions で mvn verify と文書の検査を実行するワークフローを作成する | TASK-008 |
| TASK-010 | ✅ | 例外クラス3種と、型名で実装を引く UtcpRegistry を実装する | TASK-008 |
| TASK-011 | ✅ | ServiceLoader で UtcpPlugin を読み込む既定レジストリーを実装する | TASK-010 |
| TASK-012 | ✅ | CallTemplate と認証3種のモデル、型名による JSON 変換を実装する | TASK-011 |
| TASK-013 | ✅ | JsonSchema・Tool・UtcpManual のモデルと JSON 変換を実装する | TASK-012 |
| TASK-014 | ✅ | 読み書きロック付きのインメモリーツールリポジトリーを実装する | TASK-013 |
| TASK-015 | ✅ | タグと説明文の単語一致でツールを探す検索戦略を実装する | TASK-014 |
| TASK-016 | ✅ | 後処理 filter_dict と limit_strings を実装する | TASK-013 |
| TASK-017 | ✅ | dotenv 変数ローダーと UtcpClientConfig の JSON・YAML 変換を実装する | TASK-014,TASK-015,TASK-016 |
| TASK-018 | ✅ | マニュアル名の名前空間付き変数置換と必要変数の列挙を実装する | TASK-017 |
| TASK-019 | ✅ | UtcpClient のマニュアル登録・解除と許可プロトコル判定を実装する | TASK-018 |
| TASK-020 | ✅ | UtcpClient のツール呼び出し・ストリーミング・検索を実装する | TASK-019 |
| TASK-021 | ✅ | UtcpClient の生成処理（並行登録、失敗時の巻き戻し、close）を実装する | TASK-020 |
| TASK-022 | ✅ | utcp-openapi に $ref 解決と入出力スキーマ抽出を実装する | TASK-013 |
| TASK-023 | ✅ | OpenAPI の認証スキームとサーバー変数を UTCP の形式へ変換する | TASK-022 |
| TASK-024 | ✅ | content の JSON・YAML・OpenAPI を読む text プロトコルを実装する | TASK-021,TASK-023 |
| TASK-025 | ✅ | ルートディレクトリー基準でマニュアルを読む file プロトコルを実装する | TASK-021,TASK-023 |
| TASK-026 | ✅ | HTTP 系共通の URL 検証とリダイレクト時の再検証・認証情報除去を実装する | TASK-012 |
| TASK-027 | ✅ | OAuth2 トークン取得と認証情報の組ごとのキャッシュを実装する | TASK-026 |
| TASK-028 | ✅ | http プロトコルのマニュアル取得（UTCP・OpenAPI）を実装する | TASK-021,TASK-023,TASK-027 |
| TASK-029 | ✅ | http プロトコルのツール呼び出しと引数の振り分けを実装する | TASK-028 |
| TASK-030 | ✅ | sse プロトコルの登録とイベント受信のストリーミングを実装する | TASK-029 |
| TASK-031 | ✅ | streamable_http プロトコルの登録とチャンク受信を実装する | TASK-029 |
| TASK-032 | ✅ | cli プロトコルのコマンド実行、環境変数の継承制御、マニュアル取得を実装する | TASK-021 |
| TASK-033 | ✅ | cli の引数を環境変数経由で渡す bash・PowerShell 向け置換を実装する | TASK-032 |
| TASK-034 | ✅ | mcp プロトコルの stdio・HTTP 接続とセッション管理を実装する | TASK-021,TASK-026 |
| TASK-035 | ✅ | mcp のツール・リソース登録と呼び出し結果の変換を実装する | TASK-034 |
| TASK-036 | ✅ | mcp のマニュアル単位 OAuth2（ベアラー付与、トークン検証）を実装する | TASK-035 |
| TASK-037 | ✅ | websocket の URL 検証、接続、リダイレクト時の認証情報除去を実装する | TASK-021,TASK-026,TASK-027 |
| TASK-038 | ✅ | websocket のメッセージテンプレート送信と応答形式の変換を実装する | TASK-037 |
| TASK-039 | ✅ | 4種のフレーミング方式に対応した tcp プロトコルを実装する | TASK-021 |
| TASK-040 | ✅ | 複数データグラムの応答を受け取る udp プロトコルを実装する | TASK-021 |
| TASK-041 | ✅ | プロトコルのモジュール間の依存規則と公開 API の規則を ArchUnit に追加する | TASK-024,TASK-025,TASK-031,TASK-033,TASK-036,TASK-038,TASK-039,TASK-040 |
| TASK-042 | ✅ | JSON 例の相互運用テストと、Python SDK の出力と比べる照合テストを作成する | TASK-024,TASK-025,TASK-029 |
| TASK-043 | ✅ | ローカル HTTP サーバーで登録から呼び出しまでを通す結合テストを作成する | TASK-030,TASK-031 |
| TASK-044 | ✅ | OpenWeatherMap の4つの API を模したテスト用スタブサーバーを作成する | TASK-013 |
| TASK-045 | ✅ | OpenWeatherMap の UTCP マニュアルと、file・text で読み込んで天気を取るサンプルを作成する | TASK-024,TASK-025,TASK-029,TASK-044 |
| TASK-046 | ✅ | OpenWeatherMap の OpenAPI 定義と、変換して天気を取るサンプルを作成する | TASK-023,TASK-025,TASK-029,TASK-044 |
| TASK-047 | ✅ | OpenWeatherMap を呼ぶコマンドと、cli プロトコルで呼び出すサンプルを作成する | TASK-033,TASK-044 |
| TASK-048 | ✅ | OpenWeatherMap を呼ぶ stdio の MCP サーバーと、mcp プロトコルのサンプルを作成する | TASK-036,TASK-044 |
| TASK-049 | 🧪 | utcp-examples の README に無料 API キーの取得方法とサンプルの実行方法を書く | TASK-045,TASK-046,TASK-047,TASK-048 |
| TASK-050 | 🧪 | ルートの README に導入方法、モジュール一覧、検証方法、サンプルへの案内を書く | TASK-049 |
| TASK-051 | ✅ | programming スキルのレビュー規則に照らしてすべてのモジュールを確認し、指摘を直す | TASK-001〜TASK-050 |
| TASK-052 | ✅ | 網羅できていない行と分岐を、テストを足すか、理由を説明して一覧にする | TASK-051 |
| TASK-053 | ✅ | 手元の Ollama の LLM が、質問に応じてサンプルのマニュアルのツールを選んで呼ぶサンプルを作る | TASK-045,TASK-046,TASK-047,TASK-048 |
| TASK-054 | ✅ | サンプルのマニュアルと OpenAPI の定義を、Python SDK での呼び出しと仕様の JSON Schema（あれば）で検証する | TASK-051 |
| TASK-055 | ✅ | すべてのプロトコルのモジュールとサンプルに、入力から応答までの結合テスト（Failsafe）を置き、サンプル以外の単体テストと結合テストの網羅率を分けて測り、それぞれ測った値を下限にする | TASK-052 |

## タスク詳細（補足が必要な場合のみ）

### TASK-001

- 補足: groupId は `io.nncdevel.utcp`、Java は 21 とする
- 補足: 依存ライブラリーの版と、MCP Java SDK が要求する Java の最低版をこのタスクで確認して固定する

### TASK-002

- 補足: 書式は Spotless の Eclipse JDT フォーマッターとし、設定ファイル（XML）をリポジトリーに置く。`./mvnw verify` で検査、`./mvnw spotless:apply` で整形する
- 注意: Eclipse JDT はビルド時に Eclipse の p2 リポジトリーから取得されるため、CI で取得できることも確かめる

### TASK-003

- 補足: Error Prone を動かすための JVM の起動オプションは公式文書で確認して `.mvn/jvm.config` に置く

### TASK-004

- 補足: Checkstyle は命名と公開 API の Javadoc だけを対象にし、Spotless と重なる書式の規則は無効にする

### TASK-005

- 補足: 網羅率の下限は行80%、分岐70%とし、下回ったらビルドを失敗させる。下限は TASK-055 で、モジュールごとに測った値へ置き換えた

### TASK-006

- 補足: この時点ではコアの規則（プロトコルのモジュールへの非依存、Jackson の型を公開 API に出さない、パッケージの循環禁止）だけを入れる
- 注意: utcp-architecture-tests は Maven リポジトリーへ公開しない

### TASK-007

- 補足: SonarQube は公式の Docker イメージをローカルで起動し、`./mvnw verify -Psonar` で品質ゲートの結果を待って成否を返す
- 注意: 解析結果を外部のサービスへ送らない

### TASK-008

- 補足: `./mvnw verify`、`./mvnw spotless:apply`、`./mvnw verify -Psonar`、markdownlint-cli2 の実行方法と、完了報告の前に通す検査を記載する
- 補足: 英語で書き、文書の言語の決まり（設計書とタスク一覧だけ日本語）も記載する

### TASK-009

- 未確認: GitHub 上での実行。リモートへの push が必要なため、ローカルで JDK 21 と 25 の `./mvnw verify` が通ることと YAML の構文までを確認した

### TASK-013

- 補足: JsonSchema は定義外の項目も保持する

### TASK-017

- 補足: 設定ファイルは拡張子が `.yaml` か `.yml` なら YAML、それ以外は JSON として読む

### TASK-019

- 補足: マニュアル名の正規化は Unicode の単語構成文字を対象にする（変数の名前空間を他の実装と共用できるよう、同じ規則にする）

### TASK-024

- 補足: `file_path` を渡された場合は、file プロトコルを案内するエラーにする

### TASK-026

- 補足: `test_redirect_security.py`、`test_remote_loopback_bypass.py`、`test_loopback_manual_security.py`、`test_security.py` の観点を照合する
- 注意: `HttpClient` の自動リダイレクトは無効にし、ライブラリー側で1段ずつたどる

### TASK-029

- 補足: パス引数、`header_fields`、`body_field`、残りの引数（メソッドにかかわらずクエリー。本文は `body_field` だけ。仕様の `http.md` の Parameter Handling に従う）の振り分けと、ヘッダー値の改行検査を含む

### TASK-033

- 補足: `test_cli_security.py` の観点を照合する

### TASK-036

- 補足: トークン取得時のリダイレクトは拒否し、`access_token` が空でない可視 ASCII 文字列であることを確かめる

### TASK-041

- 補足: プロトコルのモジュールがコアの許可したパッケージ（`spi`、`data`、`exception`、`registry`、`client`、`json`、`security`、`annotation`）だけを使い、`impl` とルートの `Utcp` に依存しないこと、プロトコルのモジュールどうしが依存しないこと（`utcp-openapi` を除く）、`utcp-examples` にどのモジュールも依存しないことを検査する

### TASK-042

- 補足: 相互運用は `sample_tools.json`（Python SDK）と `static/manuals/newsapi_manual.json`（仕様）を対象にする
- 補足: 照合は OpenAPI 変換、変数置換、マニュアル名の正規化を対象とし、Python SDK の出力を期待値として保存する。食い違いは仕様に照らして判断する

### TASK-044

- 補足: 現在の天気、5日間予報、ジオコーディング、逆ジオコーディングと同じ形の応答をループバックで返す。`appid` がない場合は 401 を返す
- 注意: utcp-examples は Maven リポジトリーへ公開しない

### TASK-045

- 補足: 各サンプルは `main` で実行でき、同じ処理を JUnit の動作確認テストからもスタブに向けて呼ぶ（TASK-046〜048 も同じ）
- 補足: API キーと接続先はマニュアル名の名前空間の変数（`openweather_API_KEY`、`openweather_BASE_URL`）で与え、`.env` は `.gitignore` に入れる
- 補足: ジオコーディングの API が `https://` で応答することを確かめる
- 注意: 実際の OpenWeatherMap への接続は、利用者の許可と API キーを得てから行う（TASK-046〜048 も同じ）

### TASK-046

- 補足: OpenWeatherMap は公式の OpenAPI 定義を公開していないため、4つの API を記述した定義をサンプル用に書く

### TASK-047

- 注意: CLI のサンプルは Unix 系の環境を前提にする

### TASK-048

- 補足: MCP サーバーは MCP Java SDK のサーバー機能で同じモジュールに作る

### TASK-049

- 補足: 置き場所は `utcp-examples/README.md` とし、英語で書く
- 補足: OpenWeatherMap のアカウント登録から無料 API キーの発行・確認までの手順、`.env` への設定（`openweather_API_KEY`、`openweather_BASE_URL`）、各サンプルの実行コマンドを書く
- 注意: 取得手順は書く時点の OpenWeatherMap の公式文書で確認し、出典の URL を添える

### TASK-050

- 補足: 英語で書く

### TASK-053

- 補足: LLM 経由で UTCP のツールを使う実例を示すサンプルとする。LLM の評価は作らない。`./mvnw verify` のテストは、決まった応答を返す偽の Ollama サーバーを相手にし、本物の Ollama を使わない
- 補足: ツール呼び出しはスタブに送り、OpenWeatherMap は使わない
