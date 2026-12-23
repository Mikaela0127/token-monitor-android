[English](README.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | **日本語**

[![Star で応援](https://img.shields.io/badge/Star_%E3%81%A7%E5%BF%9C%E6%8F%B4-f0b429?style=for-the-badge&logo=github&logoColor=1f2328)](https://github.com/Mikaela0127/token-monitor-android)

# Token Monitor Viewer for Android（非公式）

[![CI](https://github.com/Mikaela0127/token-monitor-android/actions/workflows/ci.yml/badge.svg)](https://github.com/Mikaela0127/token-monitor-android/actions/workflows/ci.yml)

[Token Monitor](https://github.com/Javis603/token-monitor) の Hub が集めたデータを表示する Android アプリです。今日・今月・累計のトークン使用量とコストをツール別・モデル別に、さらに各プランの上限を、スマートフォンとホーム画面のウィジェットで確認できます。

スマートフォンは読み取るだけです。使用量を自分では収集せず、数値はすべてお使いの Hub から取得します。

> **Token Monitor の公式アプリではありません。** [@1010628593](https://github.com/1010628593) さんのコミュニティ PR [Javis603/token-monitor#1241](https://github.com/Javis603/token-monitor/pull/1241)（未マージ）から始まったものです。このリポジトリはそのコードを履歴ごと引き継ぎ、[PR #1241 以降の変更](#pr-1241-以降の変更)に挙げた変更を加えています。

| ホーム | ツール | モデル | 分析 |
|---|---|---|---|
| <img src="docs/device-screenshots/01-home.jpg" width="180" alt="ホーム"> | <img src="docs/device-screenshots/02-tools.jpg" width="180" alt="ツール"> | <img src="docs/device-screenshots/03-models.jpg" width="180" alt="モデル"> | <img src="docs/device-screenshots/04-analysis.jpg" width="180" alt="分析"> |

スクリーンショットは `scripts/demo-hub.py` のサンプルデータで、実際の使用量ではありません。

## インストール

[Releases](https://github.com/Mikaela0127/token-monitor-android/releases) から APK をダウンロードしてスマートフォンで開きます。確認が表示されたら、ブラウザまたはファイルマネージャーからのインストールを許可してください。

- Android 8.0 以降が必要です。言語の選択には Android 13、外観の設定には Android 12 が必要です。
- 0.4.0 以降の APK は、このプロジェクトのリリースキーで署名した release ビルドです。証明書の SHA-256 は `e083655dc804aad4fccb02c9749c6e3c2c847dd46367cd0a1d777055313ad5d5` です。それ以前のリリース（0.2.0、0.3.0）は debug キーで署名した debug ビルドでした。
- Android はインストール済みのアプリを同じキーで署名された APK でしか更新できません。**0.3.0 以前、または PR #1241 のビルドから移行する場合は、先に一度アンインストールしてください。** 保存済みのデータ（Hub 接続と設定）が消えるため、Hub のアドレスとシークレットを手元に用意してください。以降の更新はそのまま上書きインストールできます。
- 各リリースに APK の SHA-256 を記載しています。

## 必要なもの

稼働中の Token Monitor Hub。Token Monitor デスクトップアプリに内蔵された Hub（設定 → マルチデバイス同期）か、Cloudflare Worker の Hub です。

- **手動設定**（Hub のアドレスと共有シークレット）は、リリース済みの Token Monitor で使えます。
- **コードによるペアリング**には PR #1241 の Hub 側の変更が必要なため、現時点ではその PR からビルドしたデスクトップアプリでのみ使えます。

## 接続

**手動設定。** 初回起動時に、デスクトップアプリの「設定 → マルチデバイス同期」にある Hub のアドレスと共有シークレットを入力します。

- Cloudflare Worker：`https://<name>.workers.dev`
- ローカルネットワーク内の Node Hub：`http://<host>:17321`

**同じネットワークのデスクトップとペアリング**（PR #1241 からビルドしたデスクトップアプリが必要）。デスクトップアプリで「設定 → マルチデバイス同期 → **スマートフォンをペアリング**」を開くと、6 桁のコードと `tokenmonitor://pair` リンクが表示されます。スマートフォンで「設定」を開き、「**近くのデバイス**」でデスクトップを選んでコードを入力するか、リンクを開きます。以後スマートフォンは Hub の共有シークレットではなく読み取り専用のデバイストークンを保持し、デスクトップの「**リンク済みデバイス**」に表示されて、いつでも取り消せます。ペアリング後は、ネットワークや IP アドレスが変わっても mDNS（`_tokenmonitor._tcp`）で Hub を見つけ直します。検出は同じネットワーク内の IPv4 のみです。

リクエストが失敗しても、アプリは最後に取得できたデータを表示し続け、「Hub に接続できない」「シークレットが拒否された」「Hub が終了処理中」をそれぞれ区別して知らせます。

## 共有シークレットの扱い

手動設定では、スマートフォンが Hub の共有シークレットを持ちます。このシークレットは Hub 上で書き込みや削除もできるものです。アプリ自体は読み取りしか行わず、シークレットの送り先を制限しています。

- **読み取りリクエストのみ。** シークレットは、統計・ライブストリーム・履歴・ペアリングリンクのエンドポイントへの `GET` リクエストにだけ、`Authorization` ヘッダーで付けます。URL には入れません。
- **インターネット上で平文にしない。** シークレットは `https` で送ります。平文の `http` の場合はローカルネットワークのアドレス（プライベートアドレス、Tailscale が使う `100.64.0.0/10`、`.local`、`http://nas:17321` のような単一ラベルの名前）にだけ送ります。平文の `http` では、シークレットを送る前に接続先の実際の IP アドレスを確認するので、DNS が「ローカル」な名前を公開アドレスに向けてもシークレットは渡りません。ローカルネットワーク外の平文 `http` アドレスは拒否し、`https://` を使うよう案内します。ただし平文の `http` はローカルネットワーク内では暗号化されません（また `100.64.0.0/10` は Tailscale 以外ではキャリアグレード NAT にも使われます）。信頼できるネットワークでだけ使ってください。
- **Hub と紐付け。** シークレットは入力したときの Hub のアドレスと一緒に保存します（EncryptedSharedPreferences）。アドレスを変えると、シークレットの再入力を求めます。
- **ペアリングリンクは先に確認。** `tokenmonitor://pair` リンクを開くと、Hub の名前とアドレスを表示し、確認を待ちます。

共有シークレットを持つスマートフォンは、理屈の上では Hub への書き込みに使われる可能性があります。これらのチェックは、このアプリがそれをしないことを保証するだけです。ペアリングならデバイストークンが読み取り専用なので、この問題はありません。

## 機能

- **ホーム・ツール・モデル・分析**の各ページで、今日・今月・累計の数値を表示。使用量をポスターにして共有できます。
- **ホームの上限。** 上限のあるアカウントごとに 1 枚のカードで、選んだ使用量の枠を進捗バーで表示します。既定ではすべてのアカウントを残りが少ない順に並べ、5 時間と週間の枠を表示します。「設定 → ホームの上限」で非表示・並べ替え（ホームでカードを長押ししてドラッグも可）・枠の選択ができます。
- **ウィジェット**は 4 サイズ：1×2 と 2×1（今日のトークンとコスト）、2×2（直近 7 日のグラフ付き）、4×3（今日、今月、最も使ったモデルとツール、直近 7 日のグラフ）。約 15 分ごとに更新します。
- **言語**：システムに従う、English、简体中文、繁體中文、日本語（Android 13 以降）。
- **外観**：システムに従う、ライト、ダーク（Android 12 以降）。
- **Xiaomi スーパーアイランド**（既定はオフ）：HyperOS 3 ではスーパーアイランド、HyperOS 2 ではフォーカス通知、その他の端末では通常の常駐通知を表示します。Xiaomi は承認済みのアプリにしかスーパーアイランドを表示しません（App Id、テスト端末の許可リスト、シーン審査）。App Id は Gradle プロパティ `XIAOMI_APP_ID` に設定してください。Xiaomi の [開発ガイド](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2131)を参照してください。

## ビルド

このフォルダを Android Studio で開くか、JDK 17 でコマンドラインからビルドします。`minSdk` は 26、`targetSdk` は 36 です。

```bash
./gradlew :core:test :app:assembleDebug
```

APK は `app/build/outputs/apk/debug/app-debug.apk` に出力されます。Debug ビルドは `~/.android/debug.keystore` で署名されます。同じキーを使い続けないと、上書きインストール時に `INSTALL_FAILED_UPDATE_INCOMPATIBLE` となり、先にアンインストールが必要になります。

## PR #1241 以降の変更

- 0.4.1：末尾にドットが付いた 1 語のホスト名や IP アドレス（ローカルネットワーク外に解決されることがあります）へは、平文 http で共有シークレットを送らないようにしました。印字可能な ASCII 以外の文字を含む hub のパスにも送りません。Android 14 以降では新しい LAN 検出 API を使います。繁体字中国語の表記も修正しました。
- 0.4.0：debug キーではなく、このプロジェクトのリリースキーで署名した release ビルドに変更。
- 0.3.0：上記の共有シークレットの制限。
- 0.2.0：言語の選択、外観の設定、カスタマイズとドラッグでの並べ替えができるホームの上限カード、HyperOS のすりガラス効果がない環境での不透明なボトムバー、Gradle ディストリビューションのチェックサム固定。

パッケージ名（`com.javis.tokenmonitor.remote`）は PR のままなので、PR #1241 のビルドと同時にはインストールできません。

## クレジットとライセンス

このアプリは [@1010628593](https://github.com/1010628593) さんが [Javis603/token-monitor#1241](https://github.com/Javis603/token-monitor/pull/1241) で、Javis さんの [Token Monitor](https://github.com/Javis603/token-monitor) 向けに書いたものです。上流プロジェクトと同じく MIT ライセンスです。[LICENSE](LICENSE) を参照してください。
