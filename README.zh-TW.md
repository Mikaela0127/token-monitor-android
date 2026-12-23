[English](README.md) | [简体中文](README.zh-CN.md) | **繁體中文** | [日本語](README.ja.md)

[![點個 Star 支持](https://img.shields.io/badge/%E9%BB%9E%E5%80%8B_Star_%E6%94%AF%E6%8C%81-f0b429?style=for-the-badge&logo=github&logoColor=1f2328)](https://github.com/Mikaela0127/token-monitor-android)

# Token Monitor Viewer for Android（非官方）

[![CI](https://github.com/Mikaela0127/token-monitor-android/actions/workflows/ci.yml/badge.svg)](https://github.com/Mikaela0127/token-monitor-android/actions/workflows/ci.yml)

一個 Android 應用程式，顯示 [Token Monitor](https://github.com/Javis603/token-monitor) Hub 收集到的資料：今日、本月與累計的 token 用量和費用，依工具與模型細分，以及各方案的額度，在手機上和桌面小工具裡都能看。

手機只讀取資料，本身不收集任何用量，數字都從你的 Hub 取得。

> **這不是 Token Monitor 官方應用程式。** 它源自 [@1010628593](https://github.com/1010628593) 的社群 PR [Javis603/token-monitor#1241](https://github.com/Javis603/token-monitor/pull/1241)（尚未合併）。本儲存庫保留該程式碼及其提交歷史，並加上 [PR #1241 之後的變更](#pr-1241-之後的變更)所列的改動。

| 主頁 | 工具 | 模型 | 分析 |
|---|---|---|---|
| <img src="docs/device-screenshots/01-home.jpg" width="180" alt="主頁"> | <img src="docs/device-screenshots/02-tools.jpg" width="180" alt="工具"> | <img src="docs/device-screenshots/03-models.jpg" width="180" alt="模型"> | <img src="docs/device-screenshots/04-analysis.jpg" width="180" alt="分析"> |

截圖使用 `scripts/demo-hub.py` 提供的範例資料，並非真實用量。

## 安裝

從 [Releases](https://github.com/Mikaela0127/token-monitor-android/releases) 下載 APK，在手機上開啟；系統詢問時，允許瀏覽器或檔案管理員安裝應用程式。

- 需要 Android 8.0 以上。語言選擇需要 Android 13，外觀設定需要 Android 12。
- 從 0.4.0 起，發佈的 APK 是以本專案發佈金鑰簽署的 release 建置，憑證 SHA-256 為 `e083655dc804aad4fccb02c9749c6e3c2c847dd46367cd0a1d777055313ad5d5`。先前的版本（0.2.0、0.3.0）是以 debug 金鑰簽署的 debug 建置。
- Android 只允許用同一把金鑰簽署的 APK 更新已安裝的應用程式。**從 0.3.0 或更早版本，或從 PR #1241 的建置升級時，請先解除安裝舊版一次。** 這會清除已儲存的資料（Hub 連線和設定），請先準備好 Hub 位址和密鑰。之後的更新可直接覆蓋安裝。
- 每個版本都會列出 APK 的 SHA-256。

## 需要什麼

一個正在執行的 Token Monitor Hub：Token Monitor 桌面應用程式內建的 Hub（設定 → 多裝置同步），或 Cloudflare Worker Hub。

- **手動設定**（Hub 位址和共用密鑰）適用於已發佈的 Token Monitor 版本。
- **以配對碼配對**需要 PR #1241 的 Hub 端改動，所以目前只能搭配從該 PR 建置的桌面應用程式。

## 連線

**手動設定。** 首次啟動時，填入桌面應用程式「設定 → 多裝置同步」裡的 Hub 位址和共用密鑰。

- Cloudflare Worker：`https://<name>.workers.dev`
- 區域網路上的 Node Hub：`http://<host>:17321`

**與同一網路上的桌面端配對**（需要從 PR #1241 建置的桌面應用程式）。在桌面應用程式開啟「設定 → 多裝置同步 → **配對手機**」，畫面會顯示 6 位數配對碼和 `tokenmonitor://pair` 連結。在手機上開啟「設定」，在「**附近的裝置**」裡選擇桌面端並輸入配對碼，或開啟連結。之後手機保存的是唯讀的裝置權杖，而不是 Hub 的共用密鑰；桌面端會在「**已連結的裝置**」中列出這支手機，可隨時撤銷。配對後，網路或 IP 位址變更時，手機會透過 mDNS（`_tokenmonitor._tcp`）重新找到 Hub。裝置探索僅限同一網路的 IPv4。

請求失敗時，應用程式會保留上一次成功取得的資料，並分別提示 Hub 無法連線、密鑰被拒絕和 Hub 正在停止。

## 應用程式如何處理共用密鑰

使用手動設定時，手機持有 Hub 的共用密鑰，而這把密鑰在 Hub 上也能寫入和刪除資料。應用程式本身只讀取，並限制密鑰的去向：

- **只用於讀取請求。** 密鑰只會附在對統計、即時串流、歷史和配對連結端點的 `GET` 請求上，放在 `Authorization` 標頭裡，絕不放進網址。
- **不在網際網路上明文傳送。** 密鑰只經由 `https` 傳送；若是明文 `http`，只會送往區域網路位址（私有網段、Tailscale 使用的 `100.64.0.0/10`、`.local`，以及 `http://nas:17321` 這類單段名稱）。使用明文 `http` 時，應用程式會在送出密鑰前檢查連線實際到達的 IP 位址，因此即使 DNS 把看似區域網路的名稱指向公開網路位址，也拿不到密鑰。區域網路以外的明文 `http` 位址會被拒絕，並提示改用 `https://`。明文 `http` 在區域網路內仍未加密（而且 `100.64.0.0/10` 在 Tailscale 之外也是電信業者 CGNAT 使用的網段），請只在你信任的網路上使用。
- **與 Hub 綁定。** 密鑰與輸入時的 Hub 位址一起儲存（EncryptedSharedPreferences）。更改位址時會要求重新輸入密鑰。
- **配對連結會先詢問。** 開啟 `tokenmonitor://pair` 連結時，會顯示 Hub 的名稱和位址，等你確認。

持有共用密鑰的手機理論上仍可能被用來寫入 Hub；這些檢查只確保本應用程式絕不這麼做。配對則沒有這個問題，因為裝置權杖是唯讀的。

## 功能

- **主頁、工具、模型、分析**四個頁面，顯示今日、本月和累計資料。可將用量分享為海報。
- **主頁額度。** 每個有額度的帳號一張卡片，用進度條顯示你選擇的用量區間。預設顯示所有帳號，剩餘最少的排在前面，顯示 5 小時和每週區間。可在「設定 → 主頁額度」中隱藏、排序（或在主頁長按卡片拖曳）和選擇區間。
- **桌面小工具**有四種尺寸：1×2 和 2×1（今日 token 和費用）、2×2（加上近 7 日圖表）、4×3（今日、本月、用量最高的模型和工具、近 7 日圖表）。約每 15 分鐘更新一次。
- **語言**：跟隨系統、English、简体中文、繁體中文或日本語（Android 13 以上）。
- **外觀**：跟隨系統、淺色或深色（Android 12 以上）。
- **小米超級島**（預設關閉）：HyperOS 3 顯示超級島，HyperOS 2 顯示焦點通知，其他手機顯示一般的常駐通知。小米只對已授權的應用程式顯示超級島（App Id、測試機白名單、場景審核）；請把你的 App Id 設為 Gradle 屬性 `XIAOMI_APP_ID`。參見小米的 [開發指南](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2131)。

## 建置

用 Android Studio 開啟本資料夾，或在命令列以 JDK 17 建置。`minSdk` 為 26，`targetSdk` 為 36。

```bash
./gradlew :core:test :app:assembleDebug
```

APK 位於 `app/build/outputs/apk/debug/app-debug.apk`。Debug 建置使用 `~/.android/debug.keystore` 簽署；請持續使用同一把金鑰，否則覆蓋安裝時會出現 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，需要先解除安裝。

## PR #1241 之後的變更

- 0.4.1：不再以明文 http 把共用密鑰傳送給以點結尾的單段主機名稱或 IP 位址（它們可能解析到區域網路之外），也不再傳送給含有可列印 ASCII 以外字元的 hub 路徑；Android 14 以上改用新的區域網路探索 API；修正繁體中文用詞。
- 0.4.0：改以本專案的發佈金鑰簽署 release 建置，不再使用 debug 金鑰。
- 0.3.0：上面所述的共用密鑰限制。
- 0.2.0：語言選擇、外觀設定、可自訂並可拖曳排序的主頁額度卡片、在沒有 HyperOS 毛玻璃效果時使用不透明的底部導覽列，以及鎖定 Gradle 發行版的檢查碼。

套件名稱（`com.javis.tokenmonitor.remote`）沿用 PR 的設定，因此本應用程式無法與 PR #1241 的建置同時安裝。

## 致謝與授權

本應用程式由 [@1010628593](https://github.com/1010628593) 在 [Javis603/token-monitor#1241](https://github.com/Javis603/token-monitor/pull/1241) 中為 Javis 的 [Token Monitor](https://github.com/Javis603/token-monitor) 撰寫。與上游專案相同，採用 MIT 授權；見 [LICENSE](LICENSE)。
