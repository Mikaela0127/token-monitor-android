[English](README.md) | **简体中文** | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md)

[![点个 Star 支持](https://img.shields.io/badge/%E7%82%B9%E4%B8%AA_Star_%E6%94%AF%E6%8C%81-f0b429?style=for-the-badge&logo=github&logoColor=1f2328)](https://github.com/Mikaela0127/token-monitor-android)

# Token Monitor Viewer for Android（非官方）

[![CI](https://github.com/Mikaela0127/token-monitor-android/actions/workflows/ci.yml/badge.svg)](https://github.com/Mikaela0127/token-monitor-android/actions/workflows/ci.yml)

一个 Android 应用，显示 [Token Monitor](https://github.com/Javis603/token-monitor) Hub 收集到的数据：今日、本月和累计的 token 用量与成本，按工具和模型细分，以及各套餐的额度，在手机上和桌面小部件里都能看。

手机只读取数据，本身不采集任何用量，数字都从你的 Hub 获取。

> **这不是 Token Monitor 官方应用。** 它源自 [@1010628593](https://github.com/1010628593) 的社区 PR [Javis603/token-monitor#1241](https://github.com/Javis603/token-monitor/pull/1241)（尚未合并）。本仓库保留了该代码及其提交历史，并加入了 [PR #1241 之后的变更](#pr-1241-之后的变更)中列出的改动。

| 主页 | 工具 | 模型 | 分析 |
|---|---|---|---|
| <img src="docs/device-screenshots/01-home.jpg" width="180" alt="主页"> | <img src="docs/device-screenshots/02-tools.jpg" width="180" alt="工具"> | <img src="docs/device-screenshots/03-models.jpg" width="180" alt="模型"> | <img src="docs/device-screenshots/04-analysis.jpg" width="180" alt="分析"> |

截图使用 `scripts/demo-hub.py` 提供的示例数据，并非真实用量。

## 安装

从 [Releases](https://github.com/Mikaela0127/token-monitor-android/releases) 下载 APK，在手机上打开；系统询问时，允许浏览器或文件管理器安装应用。

- 需要 Android 8.0 及以上。语言选择需要 Android 13，外观设置需要 Android 12。
- 从 0.4.0 起，发布的 APK 是用本项目发布密钥签名的 release 构建，证书 SHA-256 为 `e083655dc804aad4fccb02c9749c6e3c2c847dd46367cd0a1d777055313ad5d5`。之前的版本（0.2.0、0.3.0）是用 debug 密钥签名的 debug 构建。
- Android 只允许用同一密钥签名的 APK 更新已安装的应用。**从 0.3.0 或更早版本，或从 PR #1241 的构建升级时，请先卸载旧版一次。** 这会清除已保存的数据（Hub 连接和设置），请先准备好 Hub 地址和密钥。之后的更新可以直接覆盖安装。
- 每个版本都会列出 APK 的 SHA-256。

## 需要什么

一个正在运行的 Token Monitor Hub：Token Monitor 桌面端内置的 Hub（设置 → 多设备同步），或 Cloudflare Worker Hub。

- **手动设置**（Hub 地址和共享密钥）适用于已发布的 Token Monitor 版本。
- **用配对码配对**需要 PR #1241 的 Hub 端改动，所以目前只能配合从该 PR 构建的桌面端使用。

## 连接

**手动设置。** 首次启动时，填入桌面端「设置 → 多设备同步」里的 Hub 地址和共享密钥。

- Cloudflare Worker：`https://<name>.workers.dev`
- 局域网里的 Node Hub：`http://<host>:17321`

**与同一网络里的桌面端配对**（需要从 PR #1241 构建的桌面端）。在桌面端打开「设置 → 多设备同步 → **配对手机**」，会显示 6 位配对码和 `tokenmonitor://pair` 链接。在手机上打开「设置」，在「**附近的设备**」里选中桌面端并输入配对码，或打开链接。之后手机保存的是只读的设备令牌，而不是 Hub 的共享密钥；桌面端会在「**已链接的设备**」中列出这台手机，可随时撤销。配对后，网络或 IP 地址变化时，手机会通过 mDNS（`_tokenmonitor._tcp`）重新找到 Hub。设备发现仅限同一网络的 IPv4。

请求失败时，应用会保留上一次成功获取的数据，并分别提示 Hub 无法连接、密钥被拒绝和 Hub 正在停止。

## 应用如何处理共享密钥

使用手动设置时，手机持有 Hub 的共享密钥，而这把密钥在 Hub 上也能写入和删除数据。应用本身只读取，并限制密钥的去向：

- **只用于读取请求。** 密钥只会附在对统计、实时推送、历史和配对链接接口的 `GET` 请求上，放在 `Authorization` 请求头里，绝不放进 URL。
- **不在互联网上明文传输。** 密钥只通过 `https` 发送；如果是明文 `http`，只会发往局域网地址（私有网段、Tailscale 使用的 `100.64.0.0/10`、`.local`，以及 `http://nas:17321` 这类单段名称）。使用明文 `http` 时，应用会在发送密钥前检查连接实际到达的 IP 地址，因此即使 DNS 把“本地”名称指向公网地址，也拿不到密钥。局域网以外的明文 `http` 地址会被拒绝，并提示改用 `https://`。明文 `http` 在局域网内仍未加密（而且 `100.64.0.0/10` 在 Tailscale 之外也是运营商 CGNAT 使用的网段），请只在你信任的网络中使用。
- **与 Hub 绑定。** 密钥和输入时的 Hub 地址一起保存（EncryptedSharedPreferences）。更改地址时会要求重新输入密钥。
- **配对链接会先询问。** 打开 `tokenmonitor://pair` 链接时，会显示 Hub 的名称和地址，等你确认。

持有共享密钥的手机理论上仍可能被用来写入 Hub；这些检查只保证本应用绝不这样做。配对则没有这个问题，因为设备令牌是只读的。

## 功能

- **主页、工具、模型、分析**四个页面，显示今日、本月和累计数据。可以把用量分享为海报。
- **主页额度。** 每个有额度的账号一张卡片，用进度条显示你选择的用量窗口。默认显示所有账号，剩余最少的排在前面，显示 5 小时和每周窗口。可以在「设置 → 主页额度」中隐藏、排序（或在主页长按卡片拖动）和选择窗口。
- **桌面小部件**有四种尺寸：1×2 和 2×1（今日 token 和成本）、2×2（加上近 7 日图表）、4×3（今日、本月、用量最高的模型和工具、近 7 日图表）。大约每 15 分钟刷新一次。
- **语言**：跟随系统、English、简体中文、繁體中文或日本語（Android 13 及以上）。
- **外观**：跟随系统、浅色或深色（Android 12 及以上）。
- **小米超级岛**（默认关闭）：澎湃 OS 3 显示超级岛，澎湃 OS 2 显示焦点通知，其他手机显示普通的常驻通知。小米只对已授权的应用显示超级岛（App Id、测试机白名单、场景审核）；请把你的 App Id 配置为 Gradle 属性 `XIAOMI_APP_ID`。参见小米的 [开发指南](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2131)。

## 构建

用 Android Studio 打开本目录，或在命令行用 JDK 17 构建。`minSdk` 为 26，`targetSdk` 为 36。

```bash
./gradlew :core:test :app:assembleDebug
```

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。Debug 构建使用 `~/.android/debug.keystore` 签名；请一直使用同一密钥，否则覆盖安装时会报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，需要先卸载。

## PR #1241 之后的变更

- 0.4.1：不再通过明文 http 把共享密钥发送给以点结尾的单段主机名或 IP 地址（它们可能解析到局域网之外），也不再发送给含有可打印 ASCII 以外字符的 hub 路径；Android 14 及以上改用新的局域网发现 API；修正繁体中文用词。
- 0.4.0：改用本项目的发布密钥签名 release 构建，不再使用 debug 密钥。
- 0.3.0：上面所述的共享密钥限制。
- 0.2.0：语言选择、外观设置、可自定义并可拖动排序的主页额度卡片、在没有 HyperOS 毛玻璃效果时使用不透明的底部导航栏，以及锁定 Gradle 发行版的校验和。

包名（`com.javis.tokenmonitor.remote`）沿用 PR 的设置，因此本应用无法与 PR #1241 的构建同时安装。

## 致谢与许可

本应用由 [@1010628593](https://github.com/1010628593) 在 [Javis603/token-monitor#1241](https://github.com/Javis603/token-monitor/pull/1241) 中为 Javis 的 [Token Monitor](https://github.com/Javis603/token-monitor) 编写。与上游项目相同，采用 MIT 许可；见 [LICENSE](LICENSE)。
