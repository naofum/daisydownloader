# Daisy Downloader 仕様書（モダナイズ版）

最終更新: 2026-12-22 / バージョン: 1.0

## 1. 概要

視覚障害者向けの音声ファイル（主に mp3）へのリンクが含まれた Web ページを、Android の共有メニューから受け取り、
EPUB3（テキストのみ / 音声つきマルチメディア）に変換して端末に保存するアプリ。

- 旧アプリ `daisydownloader-archive`（targetSdk 22、ActionBarSherlock / support-v4 / Apache HttpClient / Countly / Mint 使用）を
  Kotlin + Jetpack Compose で作り直す。
- EPUB 生成は `androiddaisyreader` の方式（改修版 epublib、`VoiceEpubConverter` / `EpubAssembler` 相当の EPUB3 メディアオーバーレイ）を踏襲する。
- 生成した EPUB は `androiddaisyreader`（および他の EPUB3 リーダー）で開けることを目標とする。

## 2. 旧アプリとの違い

| 項目 | 旧アプリ | 新アプリ |
|---|---|---|
| 起動 | アプリ内のサイト一覧（metadata.xml）から書籍を選択 | ブラウザの共有メニュー / URL 入力から開始 |
| 対象サイト | サイト別パーサーをハードコード | 共有 URL から汎用的に探索（同一サイト内、深さ指定） |
| 出力形式 | DAISY 2.02 zip（ncc.html + smil + mp3） | EPUB3（テキストのみ / 音声つきマルチメディア） |
| 音声リンク | mp3 のみ | mp3（`.mp3` 拡張子） |
| 保存先 | 外部ストレージ直下 | MediaStore の `Download/DaisyDownloader/` |

## 3. 利用フロー

1. Chrome 等で音声リンクを含むページを開き、共有ボタン、またはリンクを長押し → 共有 を選ぶ。
2. 共有先に「Daisy Downloader」を選ぶとアプリが起動する。
3. 変換設定画面で「形式」と「リンクの深さ」を選び、「作成開始」を押す。
4. 進捗画面（探索 → ダウンロード → EPUB 作成 → 保存）が表示される。
5. 完了すると結果画面が表示され、「リーダーで開く」「共有」「続けて変換」を選べる。

## 4. 機能要件

### 4.1 起動経路（共有 Intent）

`MainActivity` で以下を受け付ける（`android:exported="true"`）。

| action | type / scheme | 用途 |
|---|---|---|
| `ACTION_SEND` | `text/plain` | Chrome の「ページを共有」「リンクを共有」 |
| `ACTION_SEND` | `text/html` | HTML 形式で共有された場合のフォールバック |
| `ACTION_VIEW` | `http` / `https` | リンクを「このアプリで開く」で開いた場合 |
| `ACTION_MAIN` / `LAUNCHER` | - | URL 入力画面から起動 |

- `EXTRA_TEXT`（または data URI）から最初の `http(s)://` URL を抽出する。`EXTRA_SUBJECT` はタイトル候補として保持する。
- HTML で共有された場合は最初の `<a href>` の http(s) URL を使う。
- URL が取得できない場合は URL 入力画面を表示する（通常起動時も同じ）。
- URL 入力画面では URL を編集・貼り付けできる。

### 4.2 画面と状態遷移

```
URL入力 ──「次へ」──▶ 変換設定 ──「作成開始」──▶ 実行中 ──完了──▶ 結果
                      ▲   ▲                        │
                      │   └──「設定に戻る」── 警告（音声0件）
                      │                            │
                      └──────「テキストのみで作成」──┘
                                                  └─ エラー（再試行 / 設定に戻る）
```

- **URL 入力画面**: URL 入力欄、「次へ」。共有から起動した場合は URL 確認画面を兼ね、そのまま「次へ」で設定へ進める。
- **変換設定画面**
  - 対象 URL の表示
  - 形式: 「音声つきマルチメディア EPUB」/「テキストのみ EPUB」（ラジオボタン、初期値は音声つき）
  - リンクの深さ: 0〜3（0=共有されたページのみ、1=そのページからリンクされたページまで、2・3=さらに辿る）。初期値 0
  - 深さの説明文を表示
  - 「作成開始」
- **実行中画面**
  - 段階表示（探索中 / 音声をダウンロード中 / EPUB を作成中 / 保存中）と進捗バー、件数表示（例: `3 / 12 件`）
  - 「キャンセル」ボタン（確認ダイアログのうえ中断。一時ファイルを削除）
- **警告ダイアログ（音声 0 件）**
  - 音声つきを選んだのに音声リンクが 0 件だった場合に表示。
  - メッセージ: 「音声ファイルが見つかりませんでした」
  - 選択肢: 「テキストのみで作成」（再探索せず、取得済みページからテキスト EPUB を作成）/「設定に戻る」
- **結果画面**
  - 保存先ファイル名、章数、音声失敗件数（0 件超のときのみ）、スキップしたページ数（同）
  - 「リーダーで開く」: `androiddaisyreader` に `ACTION_VIEW`（content URI, `application/epub+zip`）で渡す。未インストール時はリーダー選択、それも無ければメッセージ
  - 「共有」: `ACTION_SEND`（`EXTRA_STREAM` に content URI）
  - 「続けて変換」: URL 入力画面へ戻る
- **エラー**: 内容を表示し、「設定に戻る」を選べる。

### 4.3 ページ探索（クロール）

- 共有ページを深さ 0 とし、幅優先探索（BFS）で深さ `depth` までページを取得する。ページ内のリンク順・発見順を保つ。
- 取得: OkHttp。リダイレクト追従、タイムアウト（接続 15 秒 / 読取 30 秒）、ブラウザ相当の User-Agent、`Accept-Language: ja`。
- 文字コード: レスポンスヘッダの charset → HTML の `<meta charset>` / `http-equiv` の順で判定（jsoup の自動判定）。Shift_JIS のページにも対応する。
- ページのタイトル: `meta[property=og:title]` → `<title>` → 最初の `<h1>` → ホスト名。
- **音声リンク**: `<a href>` の URL（クエリ・フラグメントを除いたパス、大文字小文字無視）が `.mp3` で終わるもの。共有 URL 自体が `.mp3` の場合は 1 件として扱う。
  - 探索したすべてのページから収集し、URL で重複除去（最初の発見を優先）。
  - タイトル決定順:
    1. リンクテキスト（空白正規化後）
    2. `aria-label` / `title` 属性
    3. 同じ表の行内の見出し・セル（リンク以外のテキスト、`strong` 等）
    4. それより前の直近の見出し（h1〜h6）
    5. ファイル名（拡張子・URL デコード済み）
  - 「MP3」「ダウンロード」「再生」「こちら」等の汎用文言、ファイル名と同一、サイズ・時間表記のみのテキストはタイトルとして採用しない。
  - タイトルから `[MP3 2.3MB]`、`（3分20秒）` 等のサイズ・時間表記を除去する。空になった場合は「音声N」。
- **ページリンク**: `<a href>` の絶対 URL（フラグメント除去）。ヘッダ・ナビ・フッタ・サイドバー等のサイト共通部分（4.3 の本文抽出で除去する要素と同じ）のリンクは辿らない。
  - `http` / `https` のみ。`mailto:` `javascript:` `tel:` 等は除外。
  - 音声・画像・動画・文書・アーカイブ・CSS/JS 等の拡張子はページとして扱わない（`.mp3` `.jpg` `.png` `.gif` `.webp` `.svg` `.mp4` `.pdf` `.doc` `.docx` `.xls` `.xlsx` `.ppt` `.pptx` `.zip` `.gz` `.css` `.js` `.json` `.xml` 等）。
  - **同一サイト内のみ**: 共有ページのホストと同一、またはどちらかがもう一方のサブドメイン（`a == b` / `a.endsWith("." + b)` / `b.endsWith("." + a)`）。音声ファイルは別ホスト（CDN 等）でも取得可。
  - 訪問済み URL は再訪しない（循環防止）。ページ数上限 300。
  - 個々のページの取得失敗は警告に記録して続行する。共有ページ（深さ 0）の失敗はエラー。
- ページ数上限に達した場合は警告を記録する。

### 4.4 音声のダウンロード

- 音声 EPUB の場合、収集した音声リンクを 1 ファイルずつダウンロードする（同時 3 件、各 2 回までリトライ）。
- 保存先はアプリのキャッシュ配下の作業ディレクトリ（`audio/audio_0001.mp3` 連番）。完了・失敗・キャンセル時に削除する。
- 進捗は「完了ファイル数 + ダウンロード中の進捗」で算出し、`n / m 件` とパーセントを表示する。
- 失敗したファイルはスキップして続行し、結果画面に失敗件数を表示する。全件失敗の場合はエラー。
- 内容が HTML（エラーページ等）のレスポンスや 0 バイトのファイルは失敗として扱う。
- キャンセル時は進行中の通信を中断し、一時ファイルを削除する。

### 4.5 保存とファイル名

- MediaStore の Downloads に保存する（`RELATIVE_PATH = Download/DaisyDownloader`、MIME `application/epub+zip`）。ストレージ権限は不要。
- ファイル名: 書籍タイトルから `\ / : * ? " < > |` と制御文字を除去し、空白を正規化、最大 80 文字、`.epub` を付与。空になった場合は `book_yyyyMMdd_HHmmss.epub`。
- 書き込み中は `IS_PENDING=1` とし、完了後に 0 に更新する。
- 生成した EPUB の一時ファイルは保存後に削除する。

### 4.6 バックグラウンド実行

- 変換処理（探索・ダウンロード・EPUB 作成・保存）はフォアグラウンドサービス `ConversionService`（type: `dataSync`）で実行する。
- アプリを離れたり画面を消しても継続する。
- 常駐通知に進捗と「キャンセル」アクションを表示する。完了・失敗・キャンセル・音声 0 件の判断待ちで通知とサービスを終了する。
- Android 13 以上では開始前に `POST_NOTIFICATIONS` を要求する（拒否されても処理自体は続行する）。

### 4.7 エラー処理

| 状況 | 扱い |
|---|---|
| 共有ページを取得できない | エラー（「ページを取得できませんでした」+ 詳細） |
| ページの一部が取得できない | 警告に記録して続行 |
| 音声が見つからない（音声 EPUB） | 警告ダイアログ（4.2） |
| 音声の一部が失敗 | スキップして続行、結果に件数表示 |
| 音声が全件失敗 | エラー |
| テキストを 1 文字も抽出できない | エラー |
| 通信断・タイムアウト | 上記に準じる |

## 5. EPUB 仕様詳細

`androiddaisyreader` の `daisy-libraries` にある改修版 epublib を `:core` に取り込み、`VoiceEpubConverter` / `EpubAssembler` と同じ構造で生成する。

### 5.1 共通構造

```
mimetype                      … "application/epub+zip"（無圧縮・先頭エントリ）
META-INF/container.xml        … OEBPS/content.opf を指す
OEBPS/content.opf             … EPUB3 パッケージ文書（version="3.0"）
OEBPS/toc.ncx                 … NCX（epublib が目次から自動生成）
OEBPS/nav.xhtml               … EPUB3 ナビゲーション（epub:type="toc"）
OEBPS/css/style.css           … 共通スタイル
OEBPS/chapter_0001.xhtml      … 章（連番）
OEBPS/smil/chapter_0001.smil  … メディアオーバーレイ（音声つきのみ）
OEBPS/audio/audio_0001.mp3    … 音声（音声つきのみ）
```

- メタデータ: `dc:title`（書籍タイトル）、`dc:language`（`ja`）、`dc:identifier`（UUID, `urn:uuid:`）、`dc:date`（生成日）、`dc:source`（元 URL）。
- 目次（nav / NCX）は章の並び順に章タイトルを列挙する。
- 章の並び（spine）は発見順。音声つきは 1 音声 = 1 章、テキストのみは 1 ページ = 1 章。

### 5.2 音声つきマルチメディア EPUB

- 1 音声 = 1 章。
- 章 XHTML:

```xml
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="ja" lang="ja">
<head><meta charset="UTF-8"/><title>{タイトル}</title><link rel="stylesheet" type="text/css" href="css/style.css"/></head>
<body>
<h2>{タイトル}</h2>
<p><span id="s001_0001">{タイトル}</span></p>
</body>
</html>
```

- SMIL（`smil/chapter_000N.smil`）:

```xml
<smil xmlns="http://www.w3.org/ns/SMIL" version="3.0" xmlns:epub="http://www.idpf.org/2007/ops"
      epub:prefix="z3998: http://www.daisy.org/z3998/2012/vocab/structure/">
<body>
<seq id="seq_1" epub:textref="../chapter_0001.xhtml" epub:type="bodymatter chapter">
<par id="par_1">
<text src="../chapter_0001.xhtml#s001_0001"/>
<audio src="../audio/audio_0001.mp3" clipBegin="0.000s" clipEnd="12.345s"/>
</par>
</seq>
</body>
</smil>
```

- `clipEnd` は mp3 の再生時間（JLayer でフレームヘッダを走査して算出）。算出できない場合は clip 属性を省略する。
- OPF: 章 `<item>` に `media-overlay="smil_000N"`、`<itemref>` は対応する SMIL と関連付ける（epublib 改修版の `SpineReference.setMediaOverlay` を使用）。
- OPF metadata に `media:duration`（総再生時間）と章ごとの `media:duration`（`refines="#chapter_000N"`）を出力する。

### 5.3 テキストのみ EPUB

- 音声・SMIL・media-overlay・media:duration を含めない。
- 1 ページ = 1 章。章 XHTML の本文は以下で構成する。
  - 章の先頭に必ず `<h2 id="s001_0001">{章タイトル}</h2>` を置く。
  - 本文ブロックは見出し（h1〜h6）・段落（p）のみとし、すべてに一意の `id`（`s{章番号3桁}_{連番4桁}`）を付与する。
    - `id` 付きの見出し・段落にすることで、`androiddaisyreader` の EPUB テキスト読み上げ（XHTML を `Smil31Specification` でパースし、id 付き要素を読み上げる方式）で全文が読まれる。
  - ルビ（`<ruby>/<rt>/<rp>`）は保持する。
- 本文抽出ルール（jsoup）:
  - 複製した DOM から `script` `style` `noscript` `iframe` `svg` `canvas` `form` `button` `select` `input` `nav` `header` `footer` `aside` `[role=navigation]` `[role=banner]` `[role=contentinfo]` `[aria-hidden=true]` を除去する。
  - 本文ルート: `main` `[role=main]` `article` `#content` `#main` `#contents` `.content` `.main` のうち、テキストが十分にある最初の要素。無ければ `body`。
  - ブロック化:
    - h1〜h6 → 見出しブロック（元のレベル）
    - p → 段落ブロック
    - li → 「・」を先頭に付けた段落ブロック（入れ子のブロック要素を含む li は子側で処理）
    - tr → セル（th/td）のテキストを空白区切りで連結した段落ブロック
    - dt / dd → 「dt：dd」形式の段落ブロック
    - blockquote / pre → 段落ブロック（行単位で分割）
    - インライン要素: テキスト、`<br>`、ルビ、`b/strong/i/em` を保持。`a` はテキストのみ、`img` 等は除去。
  - ブロックが 1 つも取れない場合は、本文ルートのテキストを行単位で段落化する。
  - テキストが空のブロックは出力しない。同一テキストの連続重複は除去する。
  - ユーザー入力由来の文字列・XML は必ずエスケープし、XML 1.0 で不正な制御文字を除去する。

### 5.4 androiddaisyreader との互換メモ

- メディアオーバーレイ版は `Opf31Specification` が章 XHTML 内の id 付き span をセクションとして認識し、SMIL の `text`/`audio` を `Smil31Specification` が読み取る（参照実装の `VoiceEpubConverter` と同一構造）。
- テキスト版は `Opf31Specification` が章 XHTML 内の最初の id 付き見出しをセクションとして認識し、`Smil31Specification` が XHTML を直接パースして id 付き見出し・p を読み上げる。
- ファイル配置は `ZippedBookContext.getResource` がパス末尾一致で解決できるよう `OEBPS/` 配下に置く（epublib の既定）。

## 6. 非機能要件

### 6.1 アクセシビリティ

- タップ領域は最小 56dp、十分なコントラスト（Material3 テーマ、動的カラーは使わない）。
- すべての操作をボタンで完結させ、ジェスチャーを必須にしない。
- TalkBack 用に各コントロールのラベル・役割・状態を設定し、見出しには `heading()` を付ける。
- 画面遷移時にフォーカスを画面見出しへ移す。
- 進捗・警告・完了・エラーはライブリージョンで読み上げる。進捗の連続読み上げは 10% 刻みまたは段階変化時に抑制する。
- 文字サイズはシステム設定に追従する（固定 sp に依存しない）。

### 6.2 権限・ネットワーク

- `INTERNET`、`ACCESS_NETWORK_STATE`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC`、`POST_NOTIFICATIONS`（API 33+、実行時要求）。
- ストレージ権限は不要（MediaStore 使用）。
- 旧自治体サイトは http が多いため平文通信（http）を許可する。
- minSdk 29 / targetSdk 37 / compileSdk 37（minor 2。Compose 1.13.1 が compileSdk 37.1 以上を要求するため）。

### 6.3 ライセンス

- GPLv3（旧アプリ・androiddaisyreader を継承）。epublib フォーク（LGPL/BSD 由来、androiddaisyreader の改修版）を取り込む。

## 7. アーキテクチャ

```
daisydownloader/
├─ app/ … UI (Compose)、Intent 受信、ConversionService、MediaStore 保存、リーダー連携
└─ core/ … 共有テキスト解析、クローラ、EPUB3 ビルダー、MP3 再生時間、改修版 epublib
```

### 7.1 `:core`

| パッケージ / クラス | 役割 |
|---|---|
| `share.SharedTextParser` | 共有テキスト / HTML から URL 抽出 |
| `crawl.UrlUtils` | 音声 URL 判定、ページ URL 判定、同一サイト判定、正規化 |
| `crawl.HtmlScanner` | ページ解析（タイトル・音声リンク・ページリンク・本文ブロック抽出） |
| `crawl.PageCrawler` | 深さ指定 BFS クロール（`PageFetcher` を注入） |
| `crawl.OkHttpPageFetcher` | OkHttp によるページ取得（文字コード判定込み） |
| `crawl.AudioDownloader` | 音声の並列ダウンロード（同時 3、リトライ、進捗通知、キャンセル） |
| `epub.WebEpubBuilder` | EPUB3 生成（音声つき / テキストのみ） |
| `epub.Mp3Duration` | mp3 再生時間（JLayer） |
| `nl.siegmann.epublib.*` | androiddaisyreader の改修版 epublib |

### 7.2 `:app`

| クラス | 役割 |
|---|---|
| `DaisyDownloaderApp` | Application。`ConversionCoordinator` を保持 |
| `MainActivity` | 共有 Intent 受信、Compose UI ホスト、リーダー起動・共有 |
| `MainViewModel` | UI 状態（URL 入力 → 設定 → 実行 → 結果）と `ConversionCoordinator.state` の合成 |
| `ConversionCoordinator` | ジョブ状態 `StateFlow<ConversionState>` と探索結果キャッシュ |
| `ConversionService` | フォアグラウンドサービス。パイプライン実行・通知更新・キャンセル |
| `EpubStore` | MediaStore Downloads への保存 |

### 7.3 ジョブ状態（`ConversionState`）

`Idle` → `Scanning` → （`AwaitingAudioDecision`）→ `Downloading` → `Building` → `Saving` → `Completed` / `Failed`

### 7.4 ツールチェーン

- Gradle 9.5.0 / AGP 9.3.3 / Kotlin 2.2.10 / Compose（ui 1.13.1, material3 1.5.0）/ JDK 21 / compileSdk 37（minor 2）
- 依存: OkHttp 4.12.0、jsoup 1.18.1、JLayer 1.0.1.4、slf4j-api 2.0.19、coroutines 1.10.2（テスト: JUnit 4、MockWebServer、kxml2、slf4j-simple、coroutines-test）

## 8. テスト方針

- `:core` の JVM 単体テスト
  - `SharedTextParser`: プレーンテキスト・タイトル混在・HTML・URL なし
  - `UrlUtils`: 音声判定、ページ判定、同一サイト判定（サブドメイン含む）、正規化
  - `HtmlScanner`: 相対 URL、Shift_JIS、音声タイトル決定、汎用文言除外、本文抽出（ナビ除去・表・リスト・ルビ）
  - `PageCrawler`: MockWebServer で深さ 0/1/2、循環、同一サイト制限、ページ上限、失敗警告
  - `WebEpubBuilder`: zip エントリ、mimetype が先頭・無圧縮、OPF/SMIL/nav/XHTML の XML 妥当性、media-overlay、media:duration、テキスト版に音声/SMIL が無いこと、全ブロックに id があること
  - `Mp3Duration`: 合成 MP3 フレームでの再生時間
- `:app` のビルド確認（`assembleDebug`）と単体テスト
- 実機/エミュレータでの手動確認: Chrome からのページ共有・リンク共有、警告、進捗、キャンセル、完了、`androiddaisyreader` での表示・音声再生

## 9. 対象外・将来拡張

- `.mp3` 以外の音声形式（m4a/aac/ogg）の収集・メディアオーバーレイ対応
- 画像・CSS レイアウトを元ページから取り込む機能
- 複数 URL の一括変換、履歴管理、設定画面（タイトル編集、保存先変更）
- 音声 0 件時の「音声ファイルを探す深さを自動で増やす」機能

## 10. 検証結果（2026-12-22）

- 単体テスト: `:core` 64 件、`:app` 9 件がすべて成功（MockWebServer による探索 → ダウンロード → EPUB 生成の一気通貫テストを含む）。
- Android 15（API 35）エミュレータでの確認:
  - `ACTION_SEND`（text/plain、共有ページ / 共有リンク相当）から変換設定画面へ遷移し、URL が引き継がれる
  - 音声つき EPUB（深さ 0）: 音声 2 件を取得し `Download/DaisyDownloader/<タイトル>.epub` を生成。OPF の `media-overlay` / `media:duration`、SMIL の `clipBegin` / `clipEnd`、`nav.xhtml` を確認
  - テキストのみ EPUB（深さ 1）: 3 ページを 1 章ずつ収録。id 付き見出し・段落、ルビ保持、音声 / SMIL なし、サイト共通部分（ヘッダ・ナビ・フッタ）の除外を確認
  - 音声 0 件の警告ダイアログ →「テキストのみで作成」で生成（再探索なし）、および深さ 1 へ変更して音声取得できることを確認
  - 実行中のキャンセル（確認ダイアログ → 設定画面へ戻る）
  - 結果画面の「共有」（システム共有シート表示）、「リーダーで開く」（androiddaisyreader の `DaisyEbookLauncher` へ `ACTION_VIEW` + content URI を渡す）
  - 同名ファイルは MediaStore により ` (1)` などの連番が付き、結果画面には実際のファイル名が表示される
- 補足: 検証端末にインストールされていた androiddaisyreader は v1.16 で、`content://` URI をキャッシュへコピーする処理が入る前の版だったため、リーダー側で開く確認はできなかった。
  現在の androiddaisyreader ソース（v1.22）の `DaisyEbookLauncher` は `content://` をキャッシュにコピーして開く実装になっており、
  本アプリが生成する EPUB は `VoiceEpubConverter` / `EpubAssembler` と同一構造のため、v1.17 以降で開ける想定（実機での往復確認は未実施）。
