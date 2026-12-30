# Bypassing "Sign in to confirm that you're not a bot" (LOGIN_REQUIRED)

Vitreo now reproduces the ReChord / InnerTubeX playback pipeline natively: a session-scoped
InnerTube `/player` request, BotGuard PoTokens minted in an Android WebView, NewPipe's
signature/n-parameter JS transforms, per-stream `PlayerClient` media headers, and a short
Range probe before ExoPlayer gets a URL.

## What is happening
YouTube flags the anonymous IP + visitorData and returns `playabilityStatus: LOGIN_REQUIRED`
with reason `Sign in to confirm that you're not a bot`. NewPipeExtractor surfaces that as
`SigninConfirmNotBotException`; plain Innertube clients get HTTP 403 or a playability gate.

## Source order
1. **RemoteClients** (priority 1) — ReChord / InnerTubeX client inventory, PoTokens, media probe.
2. **LocalExtractor** (priority 2) — bundled NewPipeExtractor v0.27.1.
3. **Piped** (priority 3) — rotating public instances.

`StreamResolver` does not add a blanket retry on top of RemoteClients: that layer already
coalesces in-flight resolves, probes streams, and performs one controlled identity retry.
It also runs `LocalExtractor` eagerly on startup so `NewPipe.init` installs the JS player
runtime before RemoteClients needs signature/n deobfuscation.

## RemoteClients pipeline
- Loads clients from `clients.json` (bundled asset → cached copy → GitHub refresh). The
  bundled inventory is the 12-client ReChord/InnerTubeX playback set.
- Tries clients in ascending `priority`:

| Priority | Client | Login | PoToken | Notes |
|---|---|---|---|---|
| 1 | WEB_REMIX | yes | GVS video-bound | music endpoint for player; plays direct streams |
| 2 | TVHTML5 | yes | GVS video-bound | Smart TV, Cobalt UA in context |
| 3 | WEB_CREATOR | required | GVS video-bound | skipped when signed out |
| 4 | TVHTML5_SIMPLY | no | player visitor-bound + GVS video-bound | requires token, music player endpoint |
| 5 | VISIONOS | no | none | tokenless direct |
| 6 | ANDROID_VR | no | none | tokenless direct, 512 KiB media range |
| 7 | TVHTML5_SIMPLY_EMBEDDED_PLAYER | no | player visitor-bound + GVS video-bound | embedded reddit referer, requires token |
| 8 | WEB | yes | GVS video-bound | browser client |
| 9 | MWEB | yes | GVS video-bound | mobile web |
| 10 | IOS | no | none | tokenless direct |
| 11 | ANDROID | no | none | tokenless direct |
| 12 | ANDROID_MUSIC | no | none | tokenless direct |

- Request routing matches InnerTubeX: `WEB_REMIX` → `music.youtube.com`; `WEB_CREATOR` →
  `studio.youtube.com`; `MWEB` → `m.youtube.com`; player calls for clients with
  `useMusicPlayerEndpoint` → `music.youtube.com`; everything else → `www.youtube.com`.
- Headers: per-client `X-YouTube-Client-Name/Version`, `Origin`, `X-Origin`, `Referer`
  (`https://www.reddit.com/` for embedded), `Accept-Language`, `X-Goog-Api-Format-Version: 1`,
  `X-Goog-Visitor-Id`. Login-supported clients always carry a `Cookie` header with
  InnerTubeX's injected `PREF=hl=en&gl=US` (even anonymous); signed-in requests also get
  the Google session cookies, `X-Goog-AuthUser`, `X-Goog-PageId` (player only) and
  `Authorization: SAPISIDHASH ...`.
- Context: only the client definition's own fields are serialized (no derived OS/device
  fallbacks); `request` (`internalExperimentFlags: []`, `useSsl: true`) and `user`
  (`lockedSafetyMode: false`, optional `onBehalfOfUser`) are always present, matching
  InnerTubeX's `encodeDefaults=true, explicitNulls=false` shape.
- Body: `playbackContext` only for clients using signature timestamps or embedded clients,
  `html5Preference` omitted on music player endpoints, `videoCheckOk` omitted there too,
  `contentCheckOk/racyCheckOk = true`, and `thirdParty.embedUrl` for embedded requests.
  `serviceIntegrityDimensions.poToken` is sent only for visitor-bound clients
  (`TVHTML5_SIMPLY` family); web clients use GVS-only enforcement, so the video-bound token
  goes on the media URL instead (never reuse a video-bound token in the player body).
- Stream URLs: `signatureCipher`/`cipher` is resolved through NewPipe's
  `YoutubeJavaScriptPlayerManager.deobfuscateSignature`; every URL goes through the
  `n`-parameter transform; a 16-char `cpn` and, for web clients, URL-encoded `pot=` are
  appended when absent. Each stream gets `PlayerClient.forStreamUrl(url).mediaHeaders()`,
  so the googlevideo fetch repeats the exact client identity baked into the URL.
- Search tries non-music clients first (WEB_REMIX/ANDROID_MUSIC answer with music shelf
  renderers the generic parser ignores) and falls back through the rest.

## PoTokens (BotGuard in WebView)
- `PoTokenGenerator` keeps one `PoTokenWebView` per decoded visitorData session.
- It mints two tokens from the page: `playerRequestToken` (visitor-bound, from the decoded
  `visitorData` session id) and `streamingDataToken` (video-bound, from `videoId`, cached
  120 s). The visitor token is created when the page is loaded; the media token is minted
  per video. Dead/expired/other-session WebViews are recreated once; an 8 s timeout guards
  the whole mint. A broken WebView implementation (only JS `SyntaxError` or the initial
  uncaught init error) disables WebView minting for the process; transient BotGuard/JS
  errors stay retryable.
- If minting is unavailable, Settings → **Set PO token** supplies a manual fallback used
  for both tokens. Required-token clients are skipped when no token exists rather than
  burning requests.

## Media probe (ReChord rules)
After `/player` returns formats, Vitreo probes the best audio and best video/muxed streams
through the active OkHttp/proxy client before returning `StreamInfo`:
- Range start = 1 MiB when the URL's `clen` query parameter is `> 1 MiB + 16 KiB`, else 0.
- Window = `PlayerClient.rangeBytesFor(url)` (1 MiB; 512 KiB for ANDROID_VR and
  TVHTML5_SIMPLY-family). When the range is unbounded the request asks for the rest of the
  file (`bytes=start-`); `clen` bounds the end when present.
- Sends the stream's `PlayerClient` media headers (User-Agent plus Origin/Referer for
  browser-shaped clients; no Accept-Language); expects `audio/*` or `video/*`; requires at
  least 16 KiB actually read; 6 s connect/read/call timeout.
- 403/404/410 → `REFUSED`; other non-2xx except 416 → `UNREACHABLE`; 416 still has to pass
  the content-type and 16 KiB body checks like a successful response.
- Verified groups are kept, failed groups dropped. A client whose media is refused or
  unreachable is excluded for that video for 10 minutes in the current session epoch.
- A definitive `ERROR`/`UNPLAYABLE` with no transport/gate failure caches the video as
  unplayable for 10 minutes per epoch.

## Option 1 — Sign in with Google (recommended)
**Account → Sign in to YouTube** opens WebView Google sign-in and stores the `.youtube.com`
cookies in `CookieStore`. If Google blocks WebView sign-in, use **Paste cookies** with a
Cookie header from a signed-in browser.

On first signed-in request, `YouTubeSession` fetches `https://music.youtube.com/` with the
session cookies and reads the shell's page config: `DATASYNC_ID`, `DELEGATED_SESSION_ID`
(page id), `SESSION_INDEX` (authUser), `VISITOR_DATA`, `LOGGED_IN` and
`INNERTUBE_CLIENT_VERSION`. Those drive `onBehalfOfUser`, `X-Goog-PageId`,
`X-Goog-AuthUser`, visitorData and the WEB_REMIX search client version (player requests
use the client definition's pinned version). A signed-out shell does not install a scope;
a login switch during the fetch discards the stale result.

While signed in:
- Login-supported clients replay the Google session cookie plus `SAPISIDHASH`.
- Playback stays ad-free: direct `streamingData` URLs, no IMA or ad SDK.
- **IP rotation is hard-disabled** so the session keeps one stable IP.
- On a bot gate, Vitreo refreshes the session scope, closes and remints PoTokens, bumps the
  session epoch and retries once — it never touches the proxy pool or clears cookies.
- **Account → Sign out** / **Clear auth** clears cookies, visitorData, PoTokens, resets the
  session scope and re-enables anonymous rotation.

## Option 2 — Automatic IP rotation (anonymous only)
**Settings → IP rotation** manages a rotating HTTP/SOCKS5 proxy pool:
- **Fetch proxies** pulls public HTTP + SOCKS5 lists, probes each against `generate_204`,
  and keeps the fastest working entries.
- **Import proxies** takes one per line: `http://host:port`, `http://user:pass@host:port`,
  `socks5://host:port`.
- **Auto-fetch on ban** replenishes the pool when healthy proxies run low.

Anonymous rotation triggers:
- RemoteClients player gate (403/429 or bot-check text) or media probe refusal
- LocalExtractor `SigninConfirmNotBotException` / equivalent bot text (deduplicated against
  Cronet's own rotation using the proxy generation counter)
- HTTP 403/429 on YouTube/googlevideo hosts inside `CronetClient`
- ExoPlayer stream errors and transport failures
- Proactive rotation after the configured request count

Rotation mechanics:
- Banned proxy gets exponential cooldown (30 s → 1 m → 2 m … capped at 30 m) plus jitter.
- Next proxy is scored by health, latency, success rate, recency and repeat avoidance.
- On rotation, cookies are cleared, visitorData is wiped, a fresh visitorData is minted,
  the session epoch is bumped (invalidating cached exclusions/PoTokens) and PoTokens reset.
- API calls and stream/download fetches use the proxy-bound OkHttp client while rotation is
  active; Cronet is used only when direct. Up to 3 ban-rotation retries happen inside one
  HTTP request when `handleBan` is enabled; InnerTube player/search calls disable that so
  RemoteClients controls the single retry per resolve.

## Snapshot of the signed-in session scope
- `YouTubeSession.cookieHeader()` / `isSignedIn()` only count auth cookies (`SID`, `HSID`,
  `SSID`, `SAPISID`, `__Secure-3PSID`).
- WebView Google sign-in or pasted cookies are stored via `CookieStore.setCookieHeader`,
  which splits a full `name=value; name=value` header correctly.
- `AppGraph.setSignedIn` resets scope, closes PoToken WebView, clears visitorData, bumps the
  epoch and clears cookies on sign-out; it never changes proxy pool contents.

## Troubleshooting
1. Settings → Stream sources → **Refresh clients.json** and **Refresh servers**.
2. Settings → IP rotation → **Fetch proxies** (or switch Wi-Fi ↔ mobile data) while signed out.
3. Settings → Stream sources → **Set PO token** with a fresh WEB client token if WebView
   minting is unavailable on the device.
4. Settings → Stream sources → **Clear auth**, then retry; use **Force Piped only** as a last
   fallback.

Build with `./gradlew assembleRelease bundleRelease` (Java 21, Android SDK 35, arm64-v8a +
armeabi-v7a splits; use `-Xmx927m --max-workers=2` on device Termux).
