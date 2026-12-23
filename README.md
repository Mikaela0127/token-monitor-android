**English** | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [日本語](README.ja.md)

[![Star this project](https://img.shields.io/badge/Star_this_project-f0b429?style=for-the-badge&logo=github&logoColor=1f2328)](https://github.com/Mikaela0127/token-monitor-android)

# Token Monitor Viewer for Android (unofficial)

[![CI](https://github.com/Mikaela0127/token-monitor-android/actions/workflows/ci.yml/badge.svg)](https://github.com/Mikaela0127/token-monitor-android/actions/workflows/ci.yml)

An Android app that shows what a [Token Monitor](https://github.com/Javis603/token-monitor)
hub has collected: token usage and cost for today, this month and in total, broken down
by tool and model, plus your plan limits, on the phone and in home-screen widgets.

The phone only reads. It collects no usage of its own; it fetches the numbers from your
hub.

> **Not an official Token Monitor app.** It started from the community pull request
> [Javis603/token-monitor#1241](https://github.com/Javis603/token-monitor/pull/1241)
> by [@1010628593](https://github.com/1010628593), which is still open. This repository
> keeps that code with its history and adds the changes listed under
> [Changes since PR #1241](#changes-since-pr-1241).

| Home | Tools | Models | Analysis |
|---|---|---|---|
| <img src="docs/device-screenshots/01-home.jpg" width="180" alt="Home"> | <img src="docs/device-screenshots/02-tools.jpg" width="180" alt="Tools"> | <img src="docs/device-screenshots/03-models.jpg" width="180" alt="Models"> | <img src="docs/device-screenshots/04-analysis.jpg" width="180" alt="Analysis"> |

Screenshots use sample data from `scripts/demo-hub.py`, not real usage.

## Install

Download the APK from [Releases](https://github.com/Mikaela0127/token-monitor-android/releases) and open it on the phone; allow
installs from your browser or file manager when asked.

- Requires Android 8.0 or later. The language picker needs Android 13 and the
  appearance setting Android 12.
- From 0.4.0, release APKs are release builds signed with this project's release key,
  certificate SHA-256 `e083655dc804aad4fccb02c9749c6e3c2c847dd46367cd0a1d777055313ad5d5`. Earlier releases (0.2.0, 0.3.0) were debug
  builds signed with a debug key.
- Android only updates an installed app with an APK signed by the same key. **Coming
  from 0.3.0 or earlier, or from a build of PR #1241, uninstall the old app once first.**
  That removes its saved data (hub connection and settings), so have the hub address and
  secret at hand. Later updates install in place.
- Each release lists the APK's SHA-256.

## What you need

A running Token Monitor hub, which is part of the Token Monitor desktop app
(Settings → Multi-device Sync), or the Cloudflare Worker hub.

- **Manual setup** (hub address and shared secret) works with released Token Monitor
  versions.
- **Pairing with a code** needs the hub side of PR #1241, so for now it only works with
  a desktop app built from that pull request.

## Connect

**Manual setup.** On first launch, enter the hub address and the shared secret from
the desktop app's Settings → Multi-device Sync.

- Cloudflare Worker: `https://<name>.workers.dev`
- Node hub on your network: `http://<host>:17321`

**Pair with a desktop on the same network** (needs a desktop app built from PR #1241). In the desktop app open Settings →
Multi-device Sync → **Pair a phone**; it shows a 6-digit code and a `tokenmonitor://pair`
link. On the phone open Settings, pick the desktop under **Nearby devices** and enter
the code, or open the link. The phone then holds a read-only device token instead of
the hub's shared secret, and the desktop lists it under **Linked devices**, where it can
be revoked. A paired phone finds its hub again by mDNS (`_tokenmonitor._tcp`) after a
network or address change. Discovery is IPv4 and same-network only.

The app keeps the last good data when a request fails, and reports an unreachable hub,
a rejected secret and a stopping hub separately.

## How the app handles the shared secret

With manual setup the phone holds the hub's shared secret, which on the hub also allows
writes and deletes. The app itself only reads, and limits where the secret goes:

- **Read requests only.** The secret is sent only on `GET` requests to the stats, live
  stream, history and pairing-link endpoints, in the `Authorization` header, never in
  the URL.
- **No clear text over the internet.** The secret goes over `https`, or over plain
  `http` only to a local-network address (private ranges, the `100.64.0.0/10` range
  Tailscale uses, `.local`, single-label names such as `http://nas:17321`). For plain
  `http` the app checks the IP address the connection reached before it sends the
  secret, so a DNS answer pointing a "local" name at a public address does not get it.
  A plain-`http` address outside the local network is refused, with a message to use
  `https://`. Plain `http` is still unencrypted on the local network itself (and
  `100.64.0.0/10` is also carrier-grade NAT space outside Tailscale), so use it only on
  a network you trust.
- **Tied to its hub.** The secret is stored (EncryptedSharedPreferences) together with
  the hub address it was entered for. Changing the address asks for the secret again.
- **Pairing links ask first.** Opening a `tokenmonitor://pair` link shows the hub's name
  and address and waits for you to confirm.

A phone holding the shared secret could still, in principle, be used to write to the
hub; these checks only make sure this app never does. Pairing avoids the question,
since the device token is read-only.

## Features

- **Home, Tools, Models and Analysis** pages with today, this month and all-time
  figures. Share posters of your usage.
- **Home limits.** One card per limit account with progress bars for the windows you
  choose. By default every account appears, least remaining first, with its 5-hour and
  weekly windows. Hide, reorder (long-press and drag on Home) and pick windows in
  Settings → Home limits.
- **Widgets** in four sizes: 1×2 and 2×1 (today's tokens and cost), 2×2 (adds a 7-day
  chart) and 4×3 (today, this month, top model and tool, 7-day chart). They refresh
  about every 15 minutes.
- **Language**: follow the system, English, 简体中文, 繁體中文 or 日本語 (Android 13+).
- **Appearance**: follow the system, light or dark (Android 12+).
- **Xiaomi HyperOS island** (off by default): a Super Island on HyperOS 3, a focus
  notification on HyperOS 2, an ordinary ongoing notification elsewhere. Xiaomi only
  shows the island for an app it has authorized (App Id, device allowlist, scene
  review); pass your App Id to Gradle as `XIAOMI_APP_ID`. See Xiaomi's
  [development guide](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2131).

## Build

Open this folder in Android Studio, or build from the command line with JDK 17.
`minSdk` is 26, `targetSdk` 36.

```bash
./gradlew :core:test :app:assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`. Debug builds are signed with
`~/.android/debug.keystore`; keep using the same key, or installing over an existing
copy fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE` and needs an uninstall first.

## Changes since PR #1241

- 0.4.1: the shared secret is no longer sent over plain http to one-word names or IP
  addresses that end in a dot (these can resolve outside the local network), or to hub
  paths with characters outside printable ASCII. LAN discovery uses the current Android
  API on Android 14 and later. Traditional Chinese wording fixes.
- 0.4.0: release builds signed with the project's release key instead of a debug key.
- 0.3.0: the shared-secret limits described above.
- 0.2.0: language picker, appearance setting, customizable Home limit cards with drag to
  reorder, an opaque bottom bar where HyperOS glass is unavailable, and a pinned Gradle
  distribution checksum.

The package name (`com.javis.tokenmonitor.remote`) is unchanged from the pull request,
so this app and a build of PR #1241 cannot be installed side by side.

## Credits and license

The app was written by [@1010628593](https://github.com/1010628593) in
[Javis603/token-monitor#1241](https://github.com/Javis603/token-monitor/pull/1241) for
[Token Monitor](https://github.com/Javis603/token-monitor) by Javis. MIT licensed, like
the upstream project; see [LICENSE](LICENSE).
