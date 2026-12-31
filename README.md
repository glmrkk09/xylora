<div align="center">

<img src="app/src/main/res/drawable-nodpi/logo_xylora.png" alt="Xylora logo" width="120">

# Xylora

**Watch, listen and sync together. A native, ad-free YouTube and music client for Android.**

![Version](https://img.shields.io/badge/version-2.0.0-7c3aed)
![Android](https://img.shields.io/badge/Android-8.0%2B-3ddc84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.3.20-7f52ff?logo=kotlin&logoColor=white)
![License](https://img.shields.io/badge/license-GPL--3.0-blue)

[Download](https://github.com/glmrkk09/Xylora/releases/latest) · [Features](#-features) · [Build](#-build) · [Help](#-troubleshooting)

</div>

---

## 📲 Install

1. Download `xylora-release.apk` from the [latest release](https://github.com/glmrkk09/Xylora/releases/latest).
2. Open it and allow installs from your browser or file manager if Android asks.
3. Launch Xylora. Signing in is optional.

## ✨ Features

### ▶️ Playback
- Ad-free streaming with Media3 ExoPlayer, background playback and media controls
- 8D audio
- Play music stored on your device

### 🎤 Lyrics
- Word-synced and line-synced lyrics from several providers, selectable in Settings
- Romanization and lyric sharing

| Word or syllable timing | Line timing |
| --- | --- |
| YouLyPlus, BetterLyrics, lrc.red, SimpMusic, Deezer, NetEase, BiniLyrics, Unison, BetterLyrics Portato | LRCLIB, YouTube Music, QQ Music, KuGou |

### 👥 Listen Together
- Shared queue and synced playback for up to 10 people
- Voice chat, reactions and pranks (you can turn pranks off in the room)
- Host from your phone over Wi-Fi, hotspot or a Cloudflare tunnel, or run your own server

### 📥 Library and downloads
- Offline downloads with a parallel download scheduler and quality setting
- History, subscriptions, library and playback progress
- Optional Google sign-in, or paste cookies

### ⚙️ App
- English, Filipino, Español and Bahasa Indonesia
- Built-in updater with SHA-256 verification
- Remote announcements, including required-update notices
- Crash reports you can read and copy, plus an error log

## 🔀 How streams are resolved

Sources are tried in order until one works.

```mermaid
flowchart TD
    A[Play request] --> B[1. InnerTubeX]
    B -->|fails| C[2. NewPipeExtractor]
    C -->|fails| D[3. clients.json clients]
    D -->|fails| E[4. Piped]
    E -->|fails| F[5. Invidious]
```

When YouTube shows a bot check, signing in is the recommended fix. Signed-out users can also use IP rotation, network switching or a relay. See [BYPASS.md](BYPASS.md).

## 🧱 Tech stack

| Area | Used |
| --- | --- |
| UI | Jetpack Compose, Material 3, Navigation Compose |
| Media | Media3 1.5.0 (ExoPlayer, Session, Transformer) |
| Network | Cronet, OkHttp 4.12.0, Ktor 3.6.0 |
| Extraction | InnerTubeX 0.13.2, NewPipeExtractor 0.27.1 |
| Storage | Room 2.8.4, DataStore |
| Background | WorkManager, foreground services |
| Images | Coil |

## 🔐 Permissions

| Permission | Why |
| --- | --- |
| Internet, network and Wi-Fi state | Streaming and party connections |
| Record audio | Party voice chat |
| Read media and storage | Playing device music |
| Notifications and foreground services | Playback, downloads and parties |
| Install packages | In-app updates |
| Wake lock, vibrate | Keeping sessions alive and haptics |

## 🩺 Troubleshooting

<details>
<summary><b>“Sign in to confirm that you’re not a bot”</b></summary>

Sign in from the Account screen. If you stay signed out, try IP rotation in Settings or switch between Wi-Fi and mobile data.
</details>

<details>
<summary><b>Videos won’t play</b></summary>

In Settings, refresh `clients.json` and the server list, then retry.
</details>

<details>
<summary><b>An update won’t install</b></summary>

The new APK must be signed with the same key as the installed one.
</details>

<details>
<summary><b>Party invite link doesn’t connect</b></summary>

Local links only work on the host’s Wi-Fi or hotspot.
</details>

## 🛠 Build

Requirements: JDK 17 and Android SDK platform 37. The Gradle wrapper uses 8.11.1.

```bash
./gradlew assembleDebug
./gradlew assembleRelease
```

The bundled `cloudflared` binary is **arm64-v8a only**, so tunnel hosting needs an arm64 device.

### Signing

Release builds fall back to debug signing if no keystore is found.

| Variable | Fallback | Purpose |
| --- | --- | --- |
| `VITREO_KEYSTORE` | `KEYSTORE_PATH` | Keystore path |
| `VITREO_KEYSTORE_PASSWORD` | `KEYSTORE_PASSWORD` | Store password |
| `VITREO_KEY_ALIAS` | `KEY_ALIAS` | Key alias |
| `VITREO_KEY_PASSWORD` | `KEY_PASSWORD` | Key password |

## 🔧 Configuration

Set these in `gradle.properties` or pass them with `-P`:

| Property | Default | Purpose |
| --- | --- | --- |
| `xyloraRepo` | `glmrkk09/Xylora` | Repo used for updates and remote files |
| `partyServer` | `https://xylora-party.jxsyed-vfx.workers.dev` | Party server and default relay |

If you change `partyServer`, also update the invite link host in `AndroidManifest.xml`.

## 🌐 Remote files

Installed apps read these from the `main` branch:

| File | Purpose |
| --- | --- |
| `update.json` | Latest version, APK URL, SHA-256 and changelog |
| `clients.json` | Innertube client definitions |
| `servers.json` | Piped instances |
| `announcement.json` | In-app notices (`active`, `enforced`, `type`, `title`, `message`) |

The app also checks for an optional `engine.json` (`version`, `api`, `url`, `sha256`) to update the extractor.

## 🚀 Publishing a release

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Run `./gradlew assembleRelease` with your release keystore.
3. Upload the APK to a GitHub Release as `xylora-release.apk`.
4. Update `update.json` with the same version, the APK's SHA-256 and a changelog, then push to `main`.

Always sign with the same key, or installed apps cannot update.

## 🎉 Party server

**Cloudflare Worker**

```bash
cd server
npx wrangler deploy
```

Set `CERT_SHA256` in `wrangler.toml` to your signing certificate fingerprint so invite links open in the app.

**Node.js 18+**

```bash
cd server
npm start
```

## 📁 Project layout

```
app/src/main/java/com/xylora/app/
  data/       network, local database, preferences, lyrics, backup, repository
  playback/   ExoPlayer setup, media session, captions, 8D audio
  download/   download scheduler, workers, storage
  party/      party client, server, tunnel, voice
  engine/     extractor loading
  update/     app updater, tool checks, announcements
  ui/         navigation, theme, components, player, screens
  di/         manual dependency graph
server/       party server and relay
```

## 🙏 Credits

Parts of Xylora are ported or adapted from [ReChord](https://github.com/dabestakoh/ReChord), a fork of [BitChord](https://github.com/kushagrasinghx/BitChord) by Kushagra Singh. See [NOTICE](NOTICE).

## 📄 License

GPL-3.0. If you distribute Xylora, distribute its source under the same license. See [LICENSE](LICENSE).

## ⚠️ Disclaimer

Xylora is an unofficial client and is not affiliated with or endorsed by YouTube or Google. Using it may break YouTube's Terms of Service.
