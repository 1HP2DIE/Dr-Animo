<p align="center">
  <img src="docs/img/logo.png" width="112" alt="Dr Animo app icon">
</p>

<h1 align="center">Dr Animo</h1>

<p align="center">
  <a href="https://github.com/1HP2DIE/Dr-Animo/releases/latest"><b>Download APK</b></a> ·
  <a href="https://1hp2die.github.io/Dr-Animo/">Website</a> ·
  <a href="https://1hp2die.github.io/Dr-Animo/update.json">Update feed</a> ·
  <!-- release-meta:start -->
  v1.19.0 · 6.2 MB · Android 7.0+ · MIT
<!-- release-meta:end -->
</p>

<p align="center">
  <a href="https://github.com/1HP2DIE/Dr-Animo/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/1HP2DIE/Dr-Animo?label=release&color=6ee7ff"></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/license-MIT-blue.svg"></a>
  <a href="#download--install"><img alt="Android 7.0+" src="https://img.shields.io/badge/Android-7.0%2B-3ddc84.svg"></a>
</p>

> **Lawful-use notice.** Dr Animo is a general-purpose media client: a video player, a local library and a
> catalogue browser. It **hosts, mirrors, bundles and links to no content**, ships with no video, audio,
> subtitles or source endpoints, and runs no server. You choose which sources to connect it to. Use it only
> with content you own or are otherwise authorised to access under the laws that apply to you — including
> copyright, contract and the terms of any service you use it with. Do not use it to infringe rights or to
> circumvent paywalls, DRM or access controls. Details: [Legal](#legal) · [`LEGAL.md`](LEGAL.md) ·
> [`docs/dmca.html`](docs/dmca.html).

## What is Dr Animo

Dr Animo is a native Android media client, shipped as a single APK. It keeps a user-selected catalogue
offline in a local Room database and plays streams through Media3/ExoPlayer instead of a WebView, so
seeking, subtitles, tracks and resume behave like a real video player rather than a web page.

The app is built with Kotlin 2.0.21, Jetpack Compose (Material 3) and AGP 8.7.3, compiles and targets
API 35, runs from Android 7.0 (API 24), and is distributed only as a signed APK — no Play Store listing,
no ads, no telemetry SDK and no account system.

**Nothing is bundled.** The repository and the APK contain no media files, no subtitle files, no
catalogue and no third-party endpoint. A source is configuration supplied at build time by whoever
builds the APK, kept out of git; a build without one starts with an empty catalogue and cannot play
anything.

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
- Support for several playback backends configured per source, with automatic fallback in order and a
  manual server picker. A backend is enabled only when the builder configured it.
- Per-server language menu; SUB/DUB switching that changes live playback and only shows tracks the
  episode actually carries.
- Quality picker (Auto, a rendition from the master playlist, or a per-quality URL), playback speed from
  0.5x to 2x kept across episodes, and an audio/subtitle track picker for streams with multiple tracks.
- In-player episode drawer, up-next card with an autoplay-next setting, Skip intro / Skip outro (source
  markers, or community timestamps for sources that publish none) and seek-bar chapter markers.
- Seek preview thumbnails when the source publishes a WebVTT sprite index.
- Gestures: tap for controls, double-tap left/right for ±10 s (keep tapping to add more), long-press for
  accelerated seek, vertical drag on the left for brightness and on the right for volume, pinch to change
  fit. Fit / Zoom / Stretch sizing and a control lock.
- Wall-clock sleep timer (15/30/45/60 minutes or end of episode) that survives rotation and
  picture-in-picture, stops playback and lets the phone sleep.
- Resume per episode with progress saved to Room; inline player on the title page with a one-tap
  full-screen switch (or auto full screen in Settings).
- Picture-in-picture.

### Catalogues and sync

- Four catalogue slots the builder can configure, each with its own provider entry and sync control:
  anime, Hindi-dubbed anime and films, films & series, and a metadata catalogue for movies/TV that stores
  episode lists and **TMDB ids** so metadata-keyed playback backends resolve directly.
- Providers page (Settings ▸ Providers): each provider with what it carries (Anime / Movie / Series),
  language tags, its servers, title count, an Auto / Manual / Off switch and its own Sync now button.
- Background delta sync through WorkManager every 6 hours: only Auto providers are fetched, one provider
  failing does not stop the others, and a catalogue stops walking pages as soon as the tail is unchanged.
- Episode backfill policy: airing/upcoming shows weekly, missing-episode gaps weekly, completed shows
  never, finished shows with no detail only when opened. A quiet check runs about 20 seconds after app
  start for airing titles and favourites.
- Per-catalogue sync progress (page counter, title counter) and a manual sync button in Settings.

### Browse, search and discovery

- Local FTS4 search over title, alternative title, alternate titles, native title, genres and studios;
  all filtering runs on-device against Room.
- Filters: genre (multi-select), year range and decade chips, type, airing status, "Has dub", "Hindi dub
  only", kind (Anime / Movie / Series) and language.
- Sorts: Recent, Title A–Z / Z–A, Year newest/oldest and Score; right-edge A–Z rail with tap or drag
  scrub; paged grid.
- Home shelves: continue watching, new Hindi dubs, Movies & TV, recently updated, top rated, airing today
  / this week, favourites; pull-to-refresh runs a delta sync.
- Title page: poster, metadata, synopsis, tappable genre shortcuts, episode grid with per-episode
  progress and SUB/DUB/HINDI tags, resume row, favourite heart and download button.
- Schedule tab: the coming week of releases in your time zone, with an "Out" state once an episode has
  aired.
- Favourites tab and heart on any title; Library tab with a continue-watching rail and full per-episode
  history (progress bar and time ago).

### Web video hub

- A web video hub in the drawer — no account, no API key, no developer backend. **Home** tab: Continue
  watching (resume at the saved position), Recent history, and a suggestions feed that falls back
  through newest uploads from your channels → related videos for your last watch → a broad search feed,
  so it fills even without subscriptions.
- Search tabs for videos, music (songs, mixes, videos) and channel management.
- Channels: paste a channel link, `@handle`, an id or a name; channels are saved locally, each has a
  page with avatar, handle, subscribers and its uploads with next-page loading, plus a Subscribe toggle.
- Native playback through Media3: quality picker (H.264/AAC merged streams up to the heights the video
  offers, Auto ≤ 720p), speeds 0.5x–2x, Music mode (audio-only), portrait page with landscape
  full-screen, tap/seek gestures, progress bar, PiP and screen-on. Changing quality or Music mode swaps
  the media source inside the same player at the current timestamp — playback keeps its position,
  play/pause and speed instead of restarting. The player page mirrors the film/anime title page: inline
  player with back/title/PiP/settings top bar, meta pills, big **Play next** + **Music mode** row, a
  Continue watching progress card and a two-column **Up next** tile grid. Playback position is saved
  locally. The settings gear opens a grouped sheet with quality and speed choices, **Background play**
  (foreground media notification keeps audio going when you leave the app or turn the screen off),
  **Music mode**, **Picture in picture** and a **Sleep timer** (1/5/15/30/45/60 minutes or End of video).
  While backgrounded, the media notification / Quick Settings player carries play/pause,
  **previous/next video**, ±10 s rewind/forward and the system **seek bar**.
- If a video cannot be fetched directly, the app can run the request through a browser-style session on
  the device (cookies and a visitor id are kept in the app's own cookie store) and, when needed, an
  off-screen System WebView on the official page to complete a sign-in or verification that the service
  asks for, before retrying the native player. The error card also offers **Verify in browser**: a visible
  WebView on the watch page where you can sign in or complete any check, then return to the native
  player. This uses your own session only; the app does not add, block or bypass ads and is not affiliated
  with or endorsed by the service.

### Downloads and offline

- Download an episode for **offline viewing on your own device** when you are authorised to do so — pick
  one or more languages at once, a quality from the servers that have it, and a subtitle track to save
  alongside.
- Downloads run as a foreground WorkManager job with a progress/speed/time-left notification; a failed
  server switches to the next server that offers the same language.
- Progressive files resume by byte range; HLS segments are fetched in parallel and joined into one
  ordinary video file any player can open.
- Downloads page: progress, total storage, retry, change server, play offline inside Dr Animo, or "Open
  with…" another player (VLC, MX Player, etc.) through a scoped FileProvider URI. Files live under
  `Android/data/com.animo.app/files/Movies/Animo` and are removed with the app.
- Downloaded episodes play without a network; choosing another server or language still resolves online.
- Downloaded files are for personal, lawful offline use only. Do not redistribute them or share them with
  others.

### Subtitles

- Stream subtitle tracks (the VTT copy is preferred so the app's own style applies), auto-picked by
  audio: default/English for SUB, forced signs-and-songs for DUB.
- Load a local SRT, VTT, ASS or SSA file, or paste a direct link; ZIP and GZIP downloads are unwrapped.
- Online search across three keyless subtitle index services in parallel, ranked by preferred language,
  episode match and format. Title matching is token-based, rejects season/episode contradictions and
  tolerates release naming and typos.
- Subtitle style editor: text colour, size, bold/italic/uppercase, alignment, max lines, letter spacing,
  outline width and colour, shadow, background (none/box/bar) and opacity, bottom height and side margin,
  with a live preview.
- Seven built-in presets (Classic, Cinema, Boxed, Clean bar, Big & bold, Minimal, Neon) plus save/delete
  your own; the style persists between sessions and the picker remembers the chosen track for the next
  episode.
- Subtitles stay clear of the controls while scrubbing.

### Look, feel and updates

- Light, dark or system theme; six accent colours; pure black mode for OLED screens.
- Material 3 Compose UI, animated navigation, and a drawer with catalogue stats, popular genre shortcuts
  and one-tap sync.
- Support page in the drawer: Telegram channel [`@dr_animo_apk`](https://t.me/dr_animo_apk) and optional
  crypto tips (BEP20, Binance Pay).
- In-app Update Center polls [`update.json`](https://1hp2die.github.io/Dr-Animo/update.json) (6 h cache),
  compares `versionCode` and shows the update prompt once per version with the headline, changelog, size
  and a Download APK button. "Later" silences that version.
- "What's new" merges newer releases from the feed above the bundled changelog; Settings shows a "New"
  tag until it has been opened.

### Privacy and network behaviour

- No ads served by the app, no analytics SDK, no advertising ID, no account. The manifest asks only for
  network, playback/download foreground services, notifications and wake lock.
- The app keeps no server-side log and no copy of media. Progress, history, favourites and preferences
  stay in the app's local database on the device.
- Endpoint configuration is not compiled into the public repository: a builder supplies their own source
  configuration at build time, and a build without it produces an empty configuration that fails closed
  ("not provisioned") instead of shipping placeholder hosts.
- Requests are made directly from the device to the source the user configured, over the user's own
  connection. No proxy, no relay and no third-party analytics hop.
- Polite client behaviour: per-host pacing (800 ms minimum interval, exponential backoff capped at 30 s),
  a shared cookie store, and cleartext blocked (cleartext redirects are upgraded to https).

## Download and install

<!-- download-table:start -->
| | |
|---|---|
| **Version** | 1.19.0 (versionCode 31) · 30 Dec 2026 |
| **File** | `Animo-1.19.0.apk` — 6,475,795 bytes (6.2 MB download, 10.1 MB installed) |
| **Mirror** | https://1hp2die.github.io/Dr-Animo/download/Animo-1.19.0.apk |
| **GitHub release** | https://github.com/1HP2DIE/Dr-Animo/releases/tag/v1.19.0 |
| **Latest release** | https://github.com/1HP2DIE/Dr-Animo/releases/latest |
| **Package** | `com.animo.app` |
| **Requires** | Android 7.0 (API 24) or newer; compile/target SDK 35 |
| **License** | MIT |
| **SHA-256** | `b6300b2f2358e4c0ec0f22a38814d771cb9ee43febc743d2252a4024e0750dab` |
<!-- download-table:end -->

Dr Animo is distributed **APK-only** — there is no Play Store listing.

1. Tap **Download APK** and open the file from your notification shade or from Files → Downloads.
2. If Android asks, allow **Install unknown apps** for your browser or file manager.
3. Tap **Install**, then **Open**. Updating? Install straight over the old version — your library,
   history and settings stay.

<!-- install-commands:start -->
Check the file before installing:

```bash
sha256sum Animo-1.19.0.apk
# b6300b2f2358e4c0ec0f22a38814d771cb9ee43febc743d2252a4024e0750dab  Animo-1.19.0.apk
```

Install from a computer:

```bash
adb install -r Animo-1.19.0.apk
```
<!-- install-commands:end -->

**Mirror note:** the newest APK is also published on GitHub Pages under `docs/download/` because a GitHub
Release asset goes through a signed redirect to `release-assets.githubusercontent.com`, which can be slow
or throttled on some mobile networks. The Pages mirror is verified against the release sha256 before it is
committed; the GitHub Release is the fallback. Both are the same file and the same SHA-256.

The APK you download is a **player with no content in it**. Nothing plays until you configure a source you
are entitled to use (or build your own APK from source with your own configuration). See
[Legal](#legal).

## How it works

```
Source configuration ──► syncers ──► Room (source of truth) ──► Compose UI
 (supplied by the builder,          anime + FTS4 index,          Home / Browse / Detail
  never in this repo)               episodes, progress,          Library / Schedule / Favourites
                                    favourites, prefs
                                         │
                                         ▼
                     StreamRepository (routes by catalogue id band)
                                         │
                                         ▼
                     Media3/ExoPlayer + per-playback OkHttpDataSource
                     (headers needed by the source, on every request)
```

**Source configuration.** Real third-party endpoints are never committed. A builder copies
`secrets/providers.example.properties` to `secrets/providers.properties` (git-ignored), fills their own
configuration, and the Gradle task `generateProviderVault` packages it into the APK's assets. A build
without the file still succeeds and produces an empty configuration, so the app starts, shows an empty
catalogue, and source calls fail cleanly with "not provisioned".

**Sync.** `WorkManager` runs `SyncWorker` every 6 hours (`SyncScheduler`, `KEEP` so reopening the app never
resets the schedule). A syncer walks pages newest-first and stops as soon as a few consecutive pages are
unchanged; `RequestGate` paces requests and honours rate-limit headers. `ProviderSync` reads each
provider's Auto / Manual / Off preference, skips OFF entirely, and lets one provider's failure pass without
stopping the rest. `SyncPolicy` decides when an episode list is worth another request; `AiredSyncWorker`
runs a small pass after each app start.

**Read.** Every screen reads Room `Flow`s. The catalogue is an FTS4 external-content index (`unicode61`)
over title, alternative, alternate titles, native title, genres and studios. Browse and search build one
parameterised SQL statement (`FilterSql`) with every value bound as an argument; cold start renders with
zero network.

**Playback pipeline.** Each configured source has its own resolver that turns a catalogue entry into a
playable media URL and the headers the device must send. A resolver is enabled only when its configuration
is present; a 15-minute resolve cache backs playback, and a `403`/`410` during playback invalidates the
cache and triggers one re-resolve. Each playback gets its own `OkHttpDataSource.Factory` so one source's
headers are never sent to another source's requests, with a 5-retry backoff policy and HLS chunkless
preparation. All of this runs on the device against the source the user configured; the project operates
no server, proxy, relay or mirror of media.

## Build from source

Requirements:

- JDK 17 or newer (the project pins Java 17 bytecode; JDK 21 works).
- Android SDK with **Platform 35** and matching build-tools.
- The included Gradle wrapper (Gradle 8.11).
- Your own lawful source configuration if you want the build to play anything — see below.

```bash
export ANDROID_HOME=$HOME/Android/Sdk

./gradlew :app:assembleDebug        # debug APK (applicationId com.animo.app.debug)
./gradlew :app:assembleRelease      # release APK (signed when secrets/signing.properties exists)
./gradlew :app:testDebugUnitTest    # JVM unit tests
```

Toolchain: AGP 8.7.3 · Kotlin 2.0.21 · KSP 2.0.21-1.0.28 · Compose BOM 2024.12.01 · Media3 1.5.1 ·
Room 2.7.2 · OkHttp 4.12.0 · kotlinx.serialization 1.7.3 · WorkManager 2.10.0 · Coil 3.0.4 · DataStore
1.1.1 · minSdk 24 · compileSdk/targetSdk 35 · JVM target 17. Dependency injection is manual
(`di/ServiceLocator.kt`, no Hilt).

**Source configuration (optional, your own).** Real third-party endpoints are never committed. The build
reads `secrets/providers.properties`, encrypted into the APK's assets at build time:

```bash
cp secrets/providers.example.properties secrets/providers.properties
# edit the slots with your own values; keep the file out of git
```

The template lists every runtime slot the app requests. Without the file the build still succeeds and
produces an empty configuration — the app starts, shows an empty catalogue, and source calls fail cleanly
with "not provisioned". Release signing comes from `secrets/signing.properties` (`storeFile`,
`storePassword`, `keyAlias`, `keyPassword`) pointing at a keystore; without it the release build is left
unsigned instead of failing. `secrets/providers.properties`, `secrets/vault.key`,
`secrets/signing.properties` and the keystore are git-ignored.

**Tests.** There are ~665 `@Test` methods across ~90 test files under `app/src/test`, mostly pure JVM
tests for SQL/filter building, facets, parsing, stream routing, resolvers, download/HLS joining, subtitle
parsing/matching/styling, sync policy, the update feed, the configuration vault, request routing and the
web-hub parsers. A handful are live-network checks and stay out of the normal run (ignored or gated behind
`ANIMO_LIVE=1`, and skipped when `secrets/providers.properties` is absent).

## Project layout

```
app/src/main/java/com/animo/app/
  di/ServiceLocator.kt         manual dependency container
  domain/{model,repo}/         Anime, Episode, PlayableStream, Filters, repository contracts
  data/remote/                 OkHttp client, API, DTOs, mappers, request gate
  data/remote/provider/        catalogue providers and parsers
  data/hindi/                  Hindi-dub providers and catalogue/streams
  data/local/                  Room entities/DAOs, FTS4 index, migrations, FilterSql, facets
  data/sync/                   delta catalog sync, WorkManager workers, per-provider sync, SyncPolicy
  data/repo/                   repositories and id-band stream routing
  data/update/                 update feed reader and cache
  download/                    WorkManager downloads, HLS segment join, offline-first repository
  net/                         request router, per-host pacing, browser-compatible headers
  player/                      Media3 wiring and per-source resolvers
  provider/                    configuration vault and runtime slots
  subtitle/                    SRT/VTT/ASS parser, styles/presets, online sources, title matcher
  ui/                          Compose screens: shell, home, browse, detail, player, library, schedule,
                               favorites, downloads, providers, settings, changelog, update, support, theme
app/src/test/                  JVM unit tests (+ manual live checks)
app/schemas/                   exported Room schemas
assets/animo.jpg               source brand artwork
docs/                          GitHub Pages site, update feed, ARCHITECTURE.md, dmca.html, PUBLISHING.md
secrets/                       providers.example.properties tracked; real config/signing files git-ignored
tools/                         update_feed.py, changelog_to_release_notes.py, apk-size.sh
.github/workflows/             update-feed.yml (release → feed + download mirror)
```

## Known limitations

- **Search is local-only.** The app searches the synced local catalogue, so an empty catalogue has
  nothing to find until the first sync completes.
- **Sources are configured by the builder and can change or disappear.** A source whose configuration is
  missing is disabled cleanly rather than failing at startup. The project does not operate, maintain or
  vouch for any source.
- **Coverage is whatever the configured source has.** Dub audio exists only where the source supplies it;
  some titles return empty episode lists upstream.
- **First sync is not instant.** Syncs are paced to be polite to source servers and later syncs are delta
  passes.
- **Playback needs a connection unless downloaded.** The catalogue, search, progress, favourites and
  history work offline; streams are not cached unless you download an episode.
- **Lawful use is the user's responsibility.** The software is a player. Whether a given stream or download
  is lawful depends on the content, the source and your jurisdiction. Use only content you are entitled to
  access, and respect the terms of any service you use it with.

## Legal

Dr Animo is a general-purpose media client, not a content service. **It hosts no content**: no video, no
subtitle files, no catalogue, no media server, no proxy. The APK ships empty and every stream is fetched at
runtime by the device from a source the user configured, over the user's own connection. There is no
analytics SDK, no advertising ID, no account system and no log of what anyone watched.

**Use only with content you are authorised to access.** You are responsible for how you use the software
and for complying with copyright law, the terms of any service you use it with, and any other law that
applies to you. Do not use Dr Animo to reproduce, distribute or communicate copyrighted works without
permission, or to circumvent paywalls, access controls or technical protection measures. The downloads
feature is for personal offline viewing of content you are entitled to download; do not redistribute
downloaded files.

It is not affiliated with, endorsed by or licensed by any studio, distributor, platform or rights holder
(including Cartoon Network / Warner Bros. Discovery — the mascot is a fan reference, and any third-party
service or trademark is named only for identification). Titles, characters and artwork shown in the app
come from catalogues the user configured at runtime and belong to their owners. The MIT licence covers
this project's source code; it grants no rights in any content, service or trademark.

**Takedowns.** Content takedowns belong with the host that serves the file, not with this project. There
is no email address and no takedown desk; the repository is the only contact surface, and anything living
inside it or its release files is GitHub's call: <https://github.com/contact/dmca>. If a rights holder
points at one specific configured endpoint and the claim is straightforward, that endpoint can be dropped
from the shipped configuration voluntarily; sources tied to repeated valid complaints are not re-added.
Dr Animo does not claim the 17 U.S.C. § 512 safe harbour and is not a service provider hosting user
content. Voluntarily designed takedown/counter-notice steps are described in
[`docs/dmca.html`](docs/dmca.html).

Full position and detailed terms: [`LEGAL.md`](LEGAL.md) · https://1hp2die.github.io/Dr-Animo/dmca.html.

## Docs

- [`README.md`](README.md) — this file
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — layers, sync model and resolver contract
- [`docs/PUBLISHING.md`](docs/PUBLISHING.md) — release, feed and download-mirror workflow
- [`LEGAL.md`](LEGAL.md) — copyright, lawful-use and takedown position (detailed)
- [`docs/dmca.html`](docs/dmca.html) — published takedown and lawful-use page
- [Website](https://1hp2die.github.io/Dr-Animo/) · [Update feed](https://1hp2die.github.io/Dr-Animo/update.json)

## FAQ

**What is Dr Animo APK?** A native Android media client shipped as an APK — offline-first catalogue in
Room, native HLS/progressive playback on Media3/ExoPlayer, no WebView player. It is a player: it contains
no content and no source endpoints.

**Is Dr Animo free?** Yes: free APK, MIT-licensed source, no ads served by the app and no telemetry.
Optional tips and a Telegram channel live on the Support page and unlock nothing.

**Which Android versions?** Android 7.0 (API 24) and newer; the app compiles and targets API 35, and needs
no Google Play services.

**How do I install it?** Download the latest `Animo-<version>.apk` from
[Releases](https://github.com/1HP2DIE/Dr-Animo/releases/latest) or the
[Pages mirror](https://1hp2die.github.io/Dr-Animo/download/) and sideload it (`adb install -r
Animo-<version>.apk`), or open the APK on the device with "install unknown apps" allowed.

**How do I update?** Install the newer APK over the existing app — your library, history and settings
stay. If Android reports a signature mismatch on a build older than 1.13, uninstall the old app first and
install fresh. Inside the app, the Update Center checks the published feed and shows a notice with the
changelog and download link.

**Does it work offline?** Browsing, search, favourites and progress are local; downloaded episodes play
offline. Streaming an episode that is not downloaded needs a connection.

**Is it on the Play Store?** No — APK-only distribution from GitHub Releases and the project website.

**Why is playback not a WebView?** Playback runs in Media3/ExoPlayer so seeking, tracks, gestures,
subtitles and resume work natively. A System WebView is used only on the network side — to complete a
sign-in or verification a service asks for, or to clear a JavaScript challenge for a host that demands
one — after which the request is replayed over the app's HTTP stack; no app UI is rendered in it and there
is no JS bridge. It never adds or blocks ads.

**Why aren't the source sites in the repository?** Endpoints are runtime configuration, not content.
They are supplied by whoever builds the APK, kept in a local git-ignored file, so the public repo
contains the client code and no bundled hosts or media.

**Is it legal to use?** That depends on what you play and where you are. The project distributes a
player with no content; you are responsible for using sources and content you are authorised to access.
Read [Legal](#legal) and [`LEGAL.md`](LEGAL.md).

## Publishing a release

The app polls `https://1hp2die.github.io/Dr-Animo/update.json`, and the landing page renders the same feed
as its version history. Both are generated from GitHub Releases, so a published release reaches installed
builds without shipping new code first.

1. Bump `versionCode` / `versionName` in `app/build.gradle.kts` and add a `Release(...)` entry at the top
   of `app/src/main/java/com/animo/app/ui/changelog/Changelog.kt` (that file is the user-facing copy).
2. Build the signed release APK and tag it `v<version>`.
3. Publish the release with the APK asset and a body generated from the changelog, never retyped:

   ```bash
   git tag v1.15.0 && git push origin v1.15.0
   gh release create v1.15.0 release/Animo-1.15.0.apk \
     --notes-file <(python3 tools/changelog_to_release_notes.py 1.15.0)
   ```

4. `.github/workflows/update-feed.yml` runs on `release: published` (and edited/deleted/unpublished),
   regenerates `docs/update.json`, the `<!-- versions -->` block in `docs/index.html`, `docs/sitemap.xml`,
   the `docs/download/` mirror and the README's release blocks, then commits them.

`update.json` carries only the last 5 releases (`MAX_FEED_RELEASES` in `tools/update_feed.py`), keeping the
file every installed device downloads small; the landing page keeps the full history. The generator reads
`versionCode` from `app/build.gradle.kts` at the tag, verifies the release asset's sha256 before mirroring
it, removes the previous mirrored APK (the mirror keeps only the newest) and keeps the GitHub URL as
`latest.apkUrlGithub`. `--selftest` asserts the feed cap and runs in CI.

Full workflow, body format and mirror details: [`docs/PUBLISHING.md`](docs/PUBLISHING.md).
