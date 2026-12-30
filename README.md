# Vitreo

Native, ad-free YouTube client for Android. Kotlin + Jetpack Compose + Material 3, single `:app` module, everything inside the APK.

## Features

- 1080p+ ad-free streaming via Media3 ExoPlayer with DASH video + audio muxing (`MergingMediaSource`), HLS/DASH fallback, VTT subtitles, 500 MB stream cache, quality picker, speed, loop, PiP, MediaSessionService background playback.
- Four-layer `StreamSource` resolution:
  1. `InnerTubeXSource` (InnerTubeX library, ReChord's resolution: probe before use, refused-client exclusions)
  2. `LocalExtractorSource` (NewPipeExtractor)
  3. `RemoteClientsSource` (Innertube clients from `clients.json`)
  4. `PipedSource` (public instances)
  - Lookups are coalesced, cached for 20 minutes and pinned to the proxy that minted them. A bot check rotates the IP (signed out only).
  - UI shows "Retrying…" / "Switching source…" pills. Three consecutive total failures schedule a WorkManager `clients.json` refresh within 30 minutes.
- Offline downloads: Media3 `Transformer` muxes video-only + audio-only DASH streams to MP4, single streams use HTTP Range resume. Saved to private app storage, or to a `.Vitreo` folder with `.nomedia` inside a user-picked SAF folder, so galleries do not index them. Completed downloads play from the local file. Foreground service with progress notification, pause/resume/cancel/retry, parallel scheduler from settings.
- Self-updater: `update.json` manifest (version, versionCode, apkUrl, sha256, changelog), SHA-256 verified APK download, install via `PackageInstaller.Session`, 6-hour `UpdateWorker` + on-launch check, `InstallReceiver` for the user-action prompt.
- Screens: Home, Search, Channel, Playlist, Player, Downloads, Library, Subscriptions, Settings, Account.
- Local persistence: Room (progress, downloads, subscriptions, search history, library), DataStore (settings, cookie jar, clients cache), no telemetry, no accounts, no web scraping.

## Repository setup

1. The repo is set to `glmrkk09/Vitreo`. To use a different one, either:
   - edit `gradle.properties`: `vitreoRepo=yourname/vitreo`, or
   - pass `-PvitreoRepo=yourname/vitreo` to Gradle / CI (the release workflow passes `${{ github.repository }}` automatically).
2. `BuildConfig.UPDATE_BASE_URL` becomes `https://raw.githubusercontent.com/<repo>/main`, so `update.json` and `clients.json` at the repo root are fetched live by installed apps. The APK also bundles a copy of `clients.json` in assets as the offline seed.
3. Update your repo path in `update.json`'s `apkUrl` (the release workflow rewrites it on every tag).

## Build

Requirements: JDK 17, Android SDK platform 37.

```bash
./gradlew assembleDebug          # debug APK
./gradlew assembleRelease        # release APK (signed if env vars are present)
```

Release signing env vars (all optional; falls back to debug signing):

| Variable | Purpose |
| --- | --- |
| `VITREO_KEYSTORE` | path to keystore (or `KEYSTORE_PATH`) |
| `VITREO_KEYSTORE_PASSWORD` | store password |
| `VITREO_KEY_ALIAS` | key alias |
| `VITREO_KEY_PASSWORD` | key password |

## Releases and auto-updates

```bash
git tag v1.0.1
git push origin v1.0.1
```

`.github/workflows/release.yml` builds the release APK, computes its SHA-256, rewrites `update.json`, commits it to `main`, and publishes a GitHub Release with `vitreo-release.apk` and `update.json`. Installed apps pick up the new manifest within 6 hours or immediately on next launch.

If CI signs releases with a dedicated keystore, add repository secrets: `VITREO_KEYSTORE_BASE64`, `VITREO_KEYSTORE_PASSWORD`, `VITREO_KEY_ALIAS`, `VITREO_KEY_PASSWORD`.

## Updating `clients.json` remotely

Push an updated `clients.json` (same schema as `app/src/main/assets/clients.json`) to the repo root. Apps fetch it on launch, hourly via WorkManager, and after repeated resolver failures. `requiresPotoken: true` entries are skipped automatically.

Example:

```json
{
  "updated": "2026-12-27",
  "clients": [
    {
      "name": "ANDROID_VR",
      "version": "1.62.27",
      "clientNameId": 28,
      "userAgent": "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12; GB) gzip",
      "requiresPotoken": false,
      "priority": 1,
      "androidSdkVersion": 32,
      "osName": "Android",
      "osVersion": "12",
      "deviceMake": "Oculus",
      "deviceModel": "Quest 3"
    }
  ]
}
```

## Project layout

```
app/src/main/java/com/xylora/app/
  data/network/    Cronet + OkHttp, clients.json, three StreamSources, StreamResolver
  data/local/      Room entities, DAOs, database
  data/prefs/      DataStore settings
  data/repo/       VideoRepository
  playback/        ExoBuilder, PlaybackService (MediaSessionService), ProgressTracker
  download/        HlsDownloader (Transformer muxer), DownloadWorker/Scheduler/Service, MediaStoreWriter
  update/          AppUpdater, UpdateWorker, ClientsRefreshWorker, InstallReceiver
  di/              AppGraph (manual DI)
  ui/              AppNav, theme, components, screens
```
