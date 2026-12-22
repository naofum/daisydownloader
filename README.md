# Daisy Downloader（モダナイズ版）

ブラウザ（Chrome 等）で音声ファイル（mp3）へのリンクが含まれた Web ページを開き、共有メニューからこのアプリを選ぶと、
ページを探索して EPUB3（テキストのみ / 音声つきマルチメディア）を作成し、端末の `Download/DaisyDownloader/` に保存する Android アプリです。

仕様は [SPEC.md](SPEC.md) を参照してください。

## 構成

- `:app` … Jetpack Compose (Material3) の UI、共有 Intent 受信、フォアグラウンドサービス、MediaStore 保存、リーダー連携
- `:core` … URL 抽出、HTML 解析（jsoup）、深さ指定クローラ、音声ダウンローダ、EPUB3 ビルダー、MP3 再生時間計測、改修版 epublib

EPUB 生成は `../androiddaisyreader` の方式（改修版 epublib、`VoiceEpubConverter` / `EpubAssembler` 相当のメディアオーバーレイ）を踏襲しています。
`core/src/main/java/nl/siegmann/epublib/` は androiddaisyreader の `daisy-libraries` から取り込んだ改修版 epublib です（`media:duration` の meta を `<metadata>` 内に出力する修正を加えています）。

## 必要環境

- JDK 21
- Android SDK（compileSdk 37 minor 2 / targetSdk 37 / minSdk 29）
- `local.properties` に `sdk.dir` を設定（例: `sdk.dir=C\:/Users/<user>/AppData/Local/Android/Sdk`）

## ビルド・テスト

```powershell
.\gradlew.bat :core:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
```

デバッグ APK は `app/build/outputs/apk/debug/app-debug.apk` に出力されます。

## 使い方

1. Chrome 等で音声リンクを含むページを開き、共有ボタン、またはリンクを長押し →「共有」→「EPUB を作成（Daisy Downloader）」を選ぶ。
2. 変換設定画面で「音声つきマルチメディア EPUB」または「テキストのみ EPUB」、リンクをたどる深さ（0〜3）を選び「作成開始」。
3. 進捗画面では探索・ダウンロード・EPUB 作成・保存を通した全体の進捗をパーセントとプログレスバーで表示し、画面下の「キャンセル」または通知の「キャンセル」から中断できます。
4. 進捗画面のあと結果画面が表示され、「リーダーで開く」（androiddaisyreader 等）「共有」「続けて変換」を選べる。

- 画面上部にアプリ名「Daisy Downloader」の見出しと「ヘルプ」「バージョン情報」ボタンを表示します。ヘルプには共有からの起動方法を含む詳しい使い方を記載しています。
- 音声つきを選んで音声リンクが 0 件だった場合は警告ダイアログが表示され、「テキストのみで作成」または「設定に戻る」を選べます。
- 変換処理はフォアグラウンドサービスで実行され、アプリを離れたり画面を消しても継続します（進捗通知からキャンセル可能）。
- ページのリンクは同一サイト内（同じホストとそのサブドメイン）だけをたどります。音声ファイルは別ホストからでも取得します。
- ライトテーマ・ダークテーマの両方に対応し、日本語と英語の表示に対応しています（端末の言語設定に従います）。

## ライセンス

GPLv3（`LICENSE` を参照）。
