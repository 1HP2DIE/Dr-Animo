<p align="center">
  <img src="docs/img/logo.png" width="112" alt="Dr Animo app icon">
</p>

<h1 align="center">Dr Animo</h1>

<p align="center">
  <a href="https://github.com/1HP2DIE/Dr-Animo/releases/latest"><b>Download APK</b></a> ·
  <a href="https://1hp2die.github.io/Dr-Animo/">Website</a> ·
  <a href="https://1hp2die.github.io/Dr-Animo/update.json">Update feed</a> ·
  <!-- release-meta:start -->
  v1.15.0 · 5.7 MB · Android 7.0+ · MIT
<!-- release-meta:end -->
</p>

<p align="center">
  <a href="https://github.com/1HP2DIE/Dr-Animo/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/1HP2DIE/Dr-Animo?label=release&color=6ee7ff"></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/license-MIT-blue.svg"></a>
  <a href="#download--install"><img alt="Android 7.0+" src="https://img.shields.io/badge/Android-7.0%2B-3ddc84.svg"></a>
</p>

## What is Dr Animo

Dr Animo is a native Android anime client shipped as a single APK. It keeps the catalogue offline in a local Room database and plays streams through Media3/ExoPlayer instead of a WebView: the `Referer`, `Origin`, user-agent and `Accept-Language` headers are rebuilt for the playlist, every variant and every segment. That is what makes scrubbing, subtitles and resume behave like a real video player instead of a web page.

The app is built with Kotlin 2.0.21, Jetpack Compose (Material 3) and AGP 8.7.3, compiles and targets API 35, runs from Android 7.0 (API 24), and is distributed only as a signed APK — no Play Store listing, no ads, no telemetry SDK and no account system.

## Screenshots

<p align="center">
  <img src="docs/img/screenshots/home.jpg" alt="Home screen with category shortcuts and shelves" width="260">
  <img src="docs/img/screenshots/detail.jpg" alt="Title page with hero backdrop, chips and episode cards" width="260">
  <img src="docs/img/screenshots/player.jpg" alt="Inline player on the title page" width="260">
</p>
<p align="center">
  <img src="docs/img/screenshots/servers.jpg" alt="Playback servers and languages" width="260">
  <img src="docs/img/screenshots/browse.jpg" alt="Browse grid with filters and A-Z index" width="260">
  <img src="docs/img/screenshots/providers.jpg" alt="Providers page with Auto, Manual and Off per source" width="260">
</p>

## Features

### Playback

- Native HLS and progressive playback through Media3/ExoPlayer; no WebView player.
- Four stream servers for the Anime catalogue, with automatic fallback in order and a manual server picker:
  - **Server 1 (Primary)** — embed page → `getSources` → AES-256-CBC decrypt → `master.m3u8`.
  - **Server 2 (Alternative)** — AniList-keyed source with multi-audio tracks (up to seven languages where the source has them) and per-quality renditions.
  - **Server 3 (Mirror)** — AniList-keyed file mirror: one MKV per episode with original and English audio, chapters, side-car subtitles and a seek-preview index.
  - **Server 4 (Archive)** — title-matched direct-file archive with per-quality MP4 files and its own sub/dub split.
- Per-server language menu; SUB/DUB switching that changes live playback and only shows tracks the episode actually carries.
- Quality picker (Auto, a rendition from the master playlist, or a per-quality URL), playback speed from 0.5x to 2x kept across episodes, and an audio/subtitle track picker for streams with multiple tracks.
- In-player episode drawer, up-next card with an autoplay-next setting, Skip intro / Skip outro (source markers, or community timestamps for sources that publish none) and seek-bar chapter markers.
- Seek preview thumbnails when the source publishes a WebVTT sprite index.
- Gestures: tap for controls, double-tap left/right for ±10 s (keep tapping to add more), long-press for accelerated seek, vertical drag on the left for brightness and on the right for volume, pinch to change fit. Fit / Zoom / Stretch sizing and a control lock.
- Wall-clock sleep timer (15/30/45/60 minutes or end of episode) that survives rotation and picture-in-picture, stops playback and lets the phone sleep.
- Resume per episode with progress saved to Room; inline player on the title page with a one-tap full-screen switch (or auto full screen in Settings).
- Picture-in-picture.

### Catalogues and sync

- Four built-in catalogues, each with its own provider entry and sync control:
  - **Anime** — the main catalogue from the Anikoto API: airing and finished anime, SUB and DUB where the source provides them.
  - **Hindi** — two Hindi-dub sources merged into one catalogue (`toono.app` and `rareanimes.foo`), covering Hindi-dubbed anime and films.
  - **Movies & Series** — the MovieLink film/series index (films, series and dramas, language-tagged; Tamil, Telugu, Hindi and others).
  - **Cinemeta** — a keyless movie/TV catalogue (popular, new and top-rated catalogs) with full metadata, episode lists and **TMDB ids** stored on each row, so the TMDB-keyed stream servers resolve directly without a title lookup.
- Providers page (Settings ▸ Providers): each provider with what it carries (Anime / Movie / Series), language tags, its servers, title count, an Auto / Manual / Off switch and its own Sync now button.
- Background delta sync through WorkManager every 6 hours: only Auto providers are fetched, one provider failing does not stop the others, and the original catalogue stops walking pages as soon as the tail is unchanged.
- Episode backfill policy: airing/upcoming shows weekly, missing-episode gaps weekly, completed shows never, finished shows with no detail only when opened. A quiet check runs about 20 seconds after app start for airing titles and favourites.
- Per-catalogue sync progress (page counter for Movies & Series, title counter for Hindi) and a manual sync button in Settings.

### Browse, search and discovery

- Local FTS4 search over title, alternative title, alternate titles, native title, genres and studios; all filtering runs on-device against Room.
- Filters: genre (multi-select), year range and decade chips, type, airing status, "Has dub", "Hindi dub only", kind (Anime / Movie / Series) and language.
- Sorts: Recent, Title A–Z / Z–A, Year newest/oldest and Score; right-edge A–Z rail with tap or drag scrub; paged grid.
- Home shelves: continue watching, new Hindi dubs, Movies & TV (Cinemeta), recently updated, top rated, airing today / this week, favourites; pull-to-refresh runs a delta sync.
- Title page: poster, metadata, synopsis, tappable genre shortcuts, episode grid with per-episode progress and SUB/DUB/HINDI tags, resume row, favourite heart and download button.
- Schedule tab: the coming week of releases in your time zone, with an "Out" state once an episode has aired.
- Favourites tab and heart on any title; Library tab with a continue-watching rail and full per-episode history (progress bar and time ago).

### YouTube

- YouTube hub in the drawer — no account, no API key, no developer backend. **Home** tab: Continue watching (resume at the saved position), Recent history, and a suggestions feed that falls back through newest uploads from your channels → related videos for your last watch → a broad search feed, so it fills even without subscriptions.
- Search tabs for videos, YouTube Music (songs, mixes, videos) and channel management.
- Channels: paste a channel link, `@handle`, `UC…` id or a name; channels are saved locally, each has a page with avatar, handle, subscribers and its uploads with next-page loading, plus a Subscribe toggle.
- Native playback through Media3: quality picker (H.264/AAC merged streams up to the heights the video offers, Auto ≤ 720p), speeds 0.5x–2x, Music mode (audio-only), portrait page with landscape full-screen, tap/seek gestures, progress bar, PiP and screen-on. Changing quality or Music mode swaps the media source inside the same player at the current timestamp — playback keeps its position, play/pause and speed instead of restarting. Streams are direct signed media URLs in the native player, so YouTube's separate ad requests/placements never run. The player page mirrors the anime/movie title page: inline player with back/title/PiP/settings top bar, meta pills, big **Play next** + **Music mode** row, a Continue watching progress card and a two-column **Up next** tile grid (InnerTube `next`, with a search fallback). Playback position is saved locally (Continue Watching / Recent). The settings gear opens a grouped sheet with quality and speed choices, **Background play** (foreground media notification keeps audio going when you leave the app or turn the screen off), **Music mode**, **Picture in picture** and a **Sleep timer** (1/5/15/30/45/60 minutes or End of video). While backgrounded, the media notification / Quick Settings player carries play/pause, **previous/next video** (next/previous switch related videos in place even with the screen off), ±10 s rewind/forward and the system **seek bar**.
- Stream resolution (multi-fallback ladder): InnerTube (ANDROID_VR) gives plain googlevideo URLs. When YouTube bot-gates a video ("Sign in to confirm you're not a bot"), the player retries as the VISIONOS client (no JS deciphering, visitor id sent as `X-Goog-Visitor-Id`), which answers with plain adaptive formats up to 1080p. YouTube cookies and the visitor id are persisted in the shared browser store, so the app keeps one session like a returning browser. If the OkHttp call is still refused (YouTube can gate on the Android TLS fingerprint), an invisible System WebView runs the same VISIONOS request from YouTube's own Chromium origin — the reliable path — and hands the signed stream to the native player; the WebView never renders the video and has no JS bridge. A gate gets one automatic retry with a fresh session/visitor. The error card also offers **Verify in browser**: a visible WebView on the watch page where you can sign in, clear any captcha/check, or play the video there; returning retries the native player with the updated session cookies.

### Downloads and offline

- Download episodes for offline viewing; pick one or more languages at once (e.g. SUB and DUB, or Hindi), a quality from every server that has it, and a subtitle track to save alongside.
- Downloads run as a foreground WorkManager job with a progress/speed/time-left notification; a failed server switches to the next server that offers the same language.
- Progressive files resume by byte range; HLS segments are fetched in parallel and joined into one ordinary video file any player can open.
- Downloads page: progress, total storage, retry, change server, play offline inside Dr Animo, or "Open with…" another player (VLC, MX Player, etc.) through a scoped FileProvider URI. Files live under `Android/data/com.animo.app/files/Movies/Animo` and are removed with the app.
- Downloaded episodes play without a network; choosing another server or language still resolves online.

### Subtitles

- Stream subtitle tracks (the VTT copy is preferred so the app's own style applies), auto-picked by audio: default/English for SUB, forced signs-and-songs for DUB.
- Load a local SRT, VTT, ASS or SSA file, or paste a direct link; ZIP and GZIP downloads are unwrapped.
- Online search across three keyless sources (SubtitleCat, SubDL, Kitsunekko) in parallel, ranked by preferred language, episode match and format. Title matching is token-based, rejects season/episode contradictions and tolerates release naming and typos.
- Subtitle style editor: text colour, size, bold/italic/uppercase, alignment, max lines, letter spacing, outline width and colour, shadow, background (none/box/bar) and opacity, bottom height and side margin, with a live preview.
- Seven built-in presets (Classic, Cinema, Boxed, Clean bar, Big & bold, Minimal, Neon) plus save/delete your own; the style persists between sessions and the picker remembers the chosen track for the next episode.
- Subtitles stay clear of the controls while scrubbing.

### Look, feel and updates

- Light, dark or system theme; six accent colours; pure black mode for OLED screens.
- Material 3 Compose UI, animated navigation, and a drawer with catalogue stats, popular genre shortcuts and one-tap sync.
- Support page in the drawer: Telegram channel [`@dr_animo_apk`](https://t.me/dr_animo_apk) and optional crypto tips (BEP20, Binance Pay).
- In-app Update Center polls [`update.json`](https://1hp2die.github.io/Dr-Animo/update.json) (6 h cache), compares `versionCode` and shows the update prompt once per version with the headline, changelog, size and a Download APK button. "Later" silences that version.
- "What's new" merges newer releases from the feed above the bundled changelog; Settings shows a "New" tag until it has been opened.

### Privacy and network behaviour

- No ads, no analytics SDK, no advertising ID, no account. The manifest asks only for network, playback/download foreground services, notifications and wake lock.
- Provider endpoints are not compiled as strings: `secrets/providers.properties` is encrypted at build time with AES-256-GCM into `assets/pv.bin`, and the key is emitted as split, XOR-masked chunks in generated Kotlin. The vault fails closed if missing or tampered.
- Transport ladder: OkHttp first; when a host answers with a Cloudflare / DDoS-Guard / Turnstile JavaScript challenge, an off-screen System WebView solves it and the request is replayed over OkHttp with the shared `CookieManager` clearance cookie. No visible WebView, no `addJavascriptInterface`, bounded timeout and one warm-up per host.
- Per-host pacing (800 ms minimum interval, exponential backoff capped at 30 s), desktop browser headers, a shared cookie store and cleartext blocked (cleartext redirects are upgraded to https).
- Primary API rate gate: 2.2 s between request starts, a low-quota pause when under 5 requests remain, and exponential backoff on 429/403/5xx.

## Download and install

<!-- download-table:start -->
| | |
|---|---|
| **Version** | 1.15.0 (versionCode 26) · 26 Dec 2026 |
| **File** | `Animo-1.15.0.apk` — 6,003,191 bytes (5.7 MB download, 9.3 MB installed) |
| **Mirror** | https://1hp2die.github.io/Dr-Animo/download/Animo-1.15.0.apk |
| **GitHub release** | https://github.com/1HP2DIE/Dr-Animo/releases/tag/v1.15.0 |
| **Latest release** | https://github.com/1HP2DIE/Dr-Animo/releases/latest |
| **Package** | `com.animo.app` |
| **Requires** | Android 7.0 (API 24) or newer; compile/target SDK 35 |
| **License** | MIT |
| **SHA-256** | `e1179e5ef5a5c08fde83c553cfd3c036fd458e5988f39236833954680019fe84` |
<!-- download-table:end -->

Dr Animo is distributed **APK-only** — there is no Play Store listing.

1. Tap **Download APK** and open the file from your notification shade or from Files → Downloads.
2. If Android asks, allow **Install unknown apps** for your browser or file manager.
3. Tap **Install**, then **Open**. Updating? Install straight over the old version — your library, history and settings stay.

<!-- install-commands:start -->
Check the file before installing:

```bash
sha256sum Animo-1.15.0.apk
# e1179e5ef5a5c08fde83c553cfd3c036fd458e5988f39236833954680019fe84  Animo-1.15.0.apk
```

Install from a computer:

```bash
adb install -r Animo-1.15.0.apk
```
<!-- install-commands:end -->

**Mirror note:** the newest APK is also published on GitHub Pages under `docs/download/` because a GitHub Release asset goes through a signed redirect to `release-assets.githubusercontent.com`, which can be slow or throttled on some mobile networks. The Pages mirror is verified against the release sha256 before it is committed; the GitHub Release is the fallback. Both are the same file and the same SHA-256.

## How it works

```
Catalogues                           Room (source of truth)             Compose UI
  Anime (Anikoto API) ──┐            ┌──────────────────────┐
  Hindi (2 dub sites) ──┼─ syncers ─►│ anime + FTS4 index   │──Flow──► Home / Browse / Detail
  Movies & Series ──────┘ WorkManager│ episodes, progress,  │          Library / Schedule / Favourites
                                     │ favourites, prefs    │
                                     └──────────────────────┘

Playback (StreamRepository routes by animeId band)
  animeId >= 0      Anime:  S1 megaplay → S2 alternate → S3 mirror → S4 archive
  Hindi id band     Hindi:  toono / rareanimes → embed → juicy decode → master.m3u8
  MovieLink id band Films:  /p/<token> → window.__PD2 → MP4 (progressive) or HLS
  Cinemeta id band  Movies: TMDB id → Vidly / VidZee / VidNest / Castle / NetMirror / MovieBox
                                     │
                                     ▼
                    Media3/ExoPlayer + per-playback OkHttpDataSource
                    (Referer / Origin / User-Agent / Accept-Language on every request)
```

**Endpoint vault.** `secrets/providers.properties` (git-ignored) is the only place a real host exists. The Gradle task `generateProviderVault` encrypts it with AES-256-GCM into `assets/pv.bin` and emits the 32-byte key as four masked 64-bit chunks in generated Kotlin. Runtime resolution is one decrypt at startup and a map lookup per request; a build without the secrets file still succeeds and produces an empty vault, so provider calls fail with "not provisioned" instead of shipping placeholder hosts.

**Sync.** `WorkManager` runs `SyncWorker` every 6 hours (`SyncScheduler`, `KEEP` so reopening the app never resets the schedule). For the Anime catalogue, `CatalogSyncer` walks `/recent-anime` newest-first and stops as soon as a few consecutive pages are unchanged; `RequestGate` enforces 2.2 s between request starts and honours `x-ratelimit-remaining` / `x-ratelimit-reset`. `MovieLinkSyncer` walks up to 25 listing pages per run and keeps a cursor, wrapping at the end because the listing is newest-first. `CinemetaSyncer` walks the six movie/series catalogs a bounded number of pages per run and keeps a cursor across them. Hindi sync merges `toono.app` and `rareanimes.foo` into one catalogue. `ProviderSync` reads each provider's Auto / Manual / Off preference, skips OFF entirely, and lets one provider's failure pass without stopping the rest. `SyncPolicy` decides when an episode list is worth another request; `AiredSyncWorker` runs a small pass after each app start.

**Read.** Every screen reads Room `Flow`s. The catalogue is an FTS4 external-content index (`unicode61`) over title, alternative, alternate titles, native title, genres and studios. Browse and search build one parameterised SQL statement (`FilterSql`) with every value bound as an argument; cold start renders with zero network.

**Resolve and play.**

- **Megaplay (Server 1).** GET the embed page with an allowlisted referer, parse `data-id`, call `getSources`/`getSourcesNew` with `X-Requested-With`, AES-256-CBC decrypt `enc`, and play the resulting `master.m3u8`. The CDN gate is the allowlist referer (`?token=` is not required); a soft-410 page means the referer was rejected, so the resolver rotates referers and can refresh the `/domains` allowlist (6 h TTL, known values kept as fallback). Segment extensions rotate but the payload is MPEG-TS, so the extractor sniffs it. A 15-minute resolve cache backs this; a 403/410 during playback invalidates it and triggers one re-resolve.
- **Hindi.** An episode page or player link becomes an embed, the embed's `_juicycodes(...)` payload is decoded by a pure-Kotlin port of the host's decoder (no JavaScript engine), and the resulting JW Player `sources.file` is played. The CDN family gates on `Accept-Language` plus UA.
- **MovieLink.** The `/p/<token>` shell embeds `window.__PD2` with an HLS `master` and an `mp4` URL. The app prefers the progressive MP4 (Range-capable, no per-request headers) and falls back to HLS. A 400 means the token aged out and the title page is re-read for a fresh link; 403 is terminal.
- **Vidly (Server 11).** The player page is fetched once per title/episode to mint a per-render token, then `/api/sources` answers a `v1.<base64url>` envelope that is decrypted offline (12-byte nonce + keyed XOR keystream). The default `orbit` server is a multi-audio HLS master that requires `Referer`/`Origin` on every request; the `prism` server is a signed MP4 flagged `noReferrer`, so its stream carries a blank referer and Media3 sends neither header. TMDB-keyed for movies/TV and AniList-keyed for anime; no API key, no login.
- **Cinemeta.** Keyless metadata only: catalog pages (`top` / `year` / `imdbRating` for movie and series, `skip` paging) and per-title meta with `videos[]` for the episode list. Rows store `tmdbId` and `imdbId`, so the TMDB-keyed servers skip the title → IMDb → Cinemeta lookup chain.
- **Playback headers.** Each playback gets its own `OkHttpDataSource.Factory` — a shared one would leak one host's headers onto another host's segments. The same header map is sent to playlist, variants and segments, with a 5-retry backoff policy and HLS chunkless preparation.

**Transport ladder.** All third-party hosts go through `TransportRouter`: `OkHttpTransportChannel` first, then `WebViewChannel` (an off-screen System WebView that solves a JS challenge, leaves the clearance cookie in Chromium's `CookieManager`, and replays the request over OkHttp). `HostBudget` paces requests per host (800 ms minimum, exponential backoff capped at 30 s); a Wi-Fi ↔ mobile switch clears cookies, warm-up marks and cooldowns because those are tied to the previous network.

## Build from source

Requirements:

- JDK 17 or newer (the project pins Java 17 bytecode; JDK 21 works).
- Android SDK with **Platform 35** and matching build-tools.
- The included Gradle wrapper (Gradle 8.11).

```bash
export ANDROID_HOME=$HOME/Android/Sdk

./gradlew :app:assembleDebug        # debug APK (applicationId com.animo.app.debug)
./gradlew :app:assembleRelease      # release APK (signed when secrets/signing.properties exists)
./gradlew :app:testDebugUnitTest    # JVM unit tests
```

Toolchain: AGP 8.7.3 · Kotlin 2.0.21 · KSP 2.0.21-1.0.28 · Compose BOM 2024.12.01 · Media3 1.5.1 · Room 2.7.2 · OkHttp 4.12.0 · kotlinx.serialization 1.7.3 · WorkManager 2.10.0 · Coil 3.0.4 · DataStore 1.1.1 · minSdk 24 · compileSdk/targetSdk 35 · JVM target 17. Dependency injection is manual (`di/ServiceLocator.kt`, no Hilt).

**Local provider vault.** Real provider hosts are never committed. The build reads `secrets/providers.properties`, encrypted into `assets/pv.bin` at build time:

```bash
cp secrets/providers.example.properties secrets/providers.properties
# edit the slots with real values; keep the file out of git
```

The template lists every runtime slot the app requests. Without the file the build still succeeds and produces an empty vault — the app starts, shows an empty catalogue, and provider calls fail cleanly with "not provisioned". Release signing comes from `secrets/signing.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) pointing at a keystore; without it the release build is left unsigned instead of failing. `secrets/providers.properties`, `secrets/vault.key`, `secrets/signing.properties` and the keystore are git-ignored.

**Tests.** There are ~625 `@Test` methods across 84 test files under `app/src/test`, mostly pure JVM tests for SQL/filter building, facets, parsing, stream routing, resolvers, download/HLS joining, subtitle parsing/matching/styling, sync policy, the update feed, the provider vault, the transport router and the YouTube InnerTube parsers. A handful are live-network checks and stay out of the normal run (ignored or gated behind `ANIMO_LIVE=1`, and skipped when `secrets/providers.properties` is absent).

## Project layout

```
app/src/main/java/com/animo/app/
  di/ServiceLocator.kt         manual dependency container
  domain/{model,repo}/         Anime, Episode, PlayableStream, Filters, repository contracts
  data/remote/                 OkHttp client, API, DTOs, mappers, request gate
  data/remote/provider/        Anikoto and MovieLink catalogue providers and parsers
  data/hindi/                  Toono + RareAnimes providers, Juicy decoder, Hindi catalogue/streams
  data/local/                  Room entities/DAOs, FTS4 index, migrations, FilterSql, facets
  data/sync/                   delta catalog sync, WorkManager workers, per-provider sync, SyncPolicy
  data/repo/                   repositories and id-band stream routing (Anime / Hindi / MovieLink)
  data/update/                 update feed reader and cache
  download/                    WorkManager downloads, HLS segment join, offline-first repository
  net/                         TransportRouter, HostBudget, browser headers, invisible WebView channel
  player/                      Media3 wiring, Megaplay + MovieLink resolvers, alternate/mirror/archive sources
  provider/                    encrypted endpoint vault and runtime slots
  subtitle/                    SRT/VTT/ASS parser, styles/presets, online sources, title matcher
  ui/                          Compose screens: shell, home, browse, detail, player, library, schedule,
                               favorites, downloads, providers, settings, changelog, update, support, theme
app/src/test/                  377 JVM unit tests across 43 files (+ manual live checks)
app/schemas/                   exported Room schemas
assets/animo.jpg               source brand artwork
docs/                          GitHub Pages site, update feed, ARCHITECTURE.md, dmca.html, PUBLISHING.md
secrets/                       providers.example.properties tracked; real vault/signing files git-ignored
tools/                         update_feed.py, changelog_to_release_notes.py, apk-size.sh
.github/workflows/             update-feed.yml (release → feed + download mirror)
```

## Known limitations

- **Search is local-only.** The primary API has no search endpoint; the app searches the synced Room catalogue, so an empty catalogue has nothing to find until the first sync completes.
- **The sources are third-party and scraped.** Hosts rotate domains, change markup, rate-limit and disappear. A provider whose vault slots are missing is disabled cleanly rather than failing at startup, and a source that breaks needs a code update.
- **Coverage is whatever the sources have.** Dub audio exists only where an episode's source supplies it; Hindi titles are Hindi audio from the two scraped dub catalogues; Movies & Series titles generally carry a single audio track. Some titles return empty episode lists upstream.
- **First sync is not instant.** The primary API allows 60 requests / 120 s and the app paces at 2.2 s per request; the Movies & Series index walks a large listing a bounded number of pages per run; the Hindi scrape covers two sites. Later syncs are delta passes.
- **Playback needs a connection unless downloaded.** The catalogue, search, progress, favourites and history work offline; streams are not cached unless you download the episode.
- **Legal risk is outside the code.** The app consumes third-party sources that redistribute copyrighted streams; expect domain rotation, dead mirrors and takedowns.

## Legal

Dr Animo **hosts no content**: no video, no subtitle files, no catalogue, no media server. The APK ships empty and every stream is fetched at runtime from a third-party source, over the user's own connection. There is no analytics SDK, no advertising ID, no account system and no log of what anyone watched.

It is not affiliated with, endorsed by or licensed by any studio, distributor or rights holder (including Cartoon Network / Warner Bros. Discovery — the mascot is a fan reference). Titles, characters and artwork shown in the app come from third-party catalogues at runtime and belong to their owners.

**Content takedowns belong with the host that serves the file, not with this app.** There is no email address and no takedown desk for this project; the repository is the only contact surface, and anything living inside it or its release files is GitHub's call: <https://github.com/contact/dmca>. If a rights holder points at one specific endpoint and the claim is straightforward, that endpoint can be dropped from the shipped configuration voluntarily; sources tied to repeated valid complaints are not re-added. Dr Animo does not claim the 17 U.S.C. § 512 safe harbour and is not a service provider hosting user content.

Full position: [`docs/dmca.html`](docs/dmca.html) · https://1hp2die.github.io/Dr-Animo/dmca.html · summary in [`LEGAL.md`](LEGAL.md).

## Docs

- [`README.md`](README.md) — this file
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — layers, sync model and resolver contract
- [`docs/PUBLISHING.md`](docs/PUBLISHING.md) — release, feed and download-mirror workflow
- [`LEGAL.md`](LEGAL.md) — copyright and takedown position
- [`docs/dmca.html`](docs/dmca.html) — full takedown page
- [Website](https://1hp2die.github.io/Dr-Animo/) · [Update feed](https://1hp2die.github.io/Dr-Animo/update.json)

## FAQ

**What is Dr Animo APK?** A native Android anime client shipped as an APK — offline-first catalogue in Room, native HLS/progressive playback on Media3/ExoPlayer, no WebView player.

**Is Dr Animo free?** Yes: free APK, MIT-licensed source, no ads and no telemetry. Optional tips and a Telegram channel live on the Support page and unlock nothing.

**Which Android versions?** Android 7.0 (API 24) and newer; the app compiles and targets API 35, and needs no Google Play services.

**How do I install it?** Download `Animo-1.14.0.apk` from [Releases](https://github.com/1HP2DIE/Dr-Animo/releases/latest) or the [Pages mirror](https://1hp2die.github.io/Dr-Animo/download/Animo-1.14.0.apk) and sideload it (`adb install -r Animo-1.14.0.apk`), or open the APK on the device with "install unknown apps" allowed.

**How do I update?** Install the newer APK over the existing app — your library, history and settings stay. If Android reports a signature mismatch on a build older than 1.13, uninstall the old app first and install fresh. Inside the app, the Update Center checks the published feed and shows a notice with the changelog and download link.

**Does it work offline?** Browsing, search, favourites and progress are local; downloaded episodes play offline. Streaming an episode that is not downloaded needs a connection.

**Is it on the Play Store?** No — APK-only distribution from GitHub Releases and the project website.

**Why is playback not a WebView?** Playback runs in Media3/ExoPlayer so seeking, tracks, gestures, subtitles and resume work natively. A System WebView is used only invisibly on the network side to clear a JavaScript challenge for a host that demands one, after which the request is replayed over OkHttp; no app UI is rendered in it and there is no JS bridge.

**Why aren't the provider sites in the repository?** Endpoints are runtime configuration. They are kept in a local, git-ignored file and encrypted into the build's provider vault, so the public repo contains the client code and no bundled hosts or media.

## Publishing a release

The app polls `https://1hp2die.github.io/Dr-Animo/update.json`, and the landing page renders the same feed as its version history. Both are generated from GitHub Releases, so a published release reaches installed builds without shipping new code first.

1. Bump `versionCode` / `versionName` in `app/build.gradle.kts` and add a `Release(...)` entry at the top of `app/src/main/java/com/animo/app/ui/changelog/Changelog.kt` (that file is the user-facing copy).
2. Build the signed release APK and tag it `v<version>`.
3. Publish the release with the APK asset and a body generated from the changelog, never retyped:

   ```bash
   git tag v1.14.0 && git push origin v1.14.0
   gh release create v1.14.0 release/Animo-1.14.0.apk \
     --notes-file <(python3 tools/changelog_to_release_notes.py 1.14.0)
   ```

4. `.github/workflows/update-feed.yml` runs on `release: published` (and edited/deleted/unpublished), regenerates `docs/update.json`, the `<!-- versions -->` block in `docs/index.html`, `docs/sitemap.xml` and the `docs/download/` mirror, then commits them.

`update.json` carries only the last 5 releases (`MAX_FEED_RELEASES` in `tools/update_feed.py`), keeping the file every installed device downloads small; the landing page keeps the full history. The generator reads `versionCode` from `app/build.gradle.kts` at the tag, verifies the release asset's sha256 before mirroring it, removes the previous mirrored APK (the mirror keeps only the newest) and keeps the GitHub URL as `latest.apkUrlGithub`. `--selftest` asserts the feed cap and runs in CI.

Full workflow, body format and mirror details: [`docs/PUBLISHING.md`](docs/PUBLISHING.md).
