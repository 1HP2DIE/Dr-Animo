# Animo — Architecture

Offline-first native Android media client with a **native stream resolver** (no WebView player, no iframe)
feeding ExoPlayer/Media3.

> **Legal scope.** This document describes client software only. Dr Animo hosts no content and bundles no
> third-party endpoints: sources are configured by whoever builds the APK, outside this repository. Use it
> only with content you are entitled to access — see [`../LEGAL.md`](../LEGAL.md).

---

## Non-negotiables

1. **The app never treats a catalogue entry as a playable URL.** A catalogue entry is metadata; the
   source's resolver turns it into a playable media URL at play time.
2. **Respect rate limits.** All catalogue traffic goes through the sync layer with throttling and backoff.
   UI never hits the network directly for lists — it reads Room.
3. **Send the headers the source requires** on every media request (playlist and every segment), from a
   per-playback data source so one source's headers never leak onto another's requests.
4. **Bulk sync is paged** with a bounded number of pages per run and a cursor.
5. **Cache-or-crash:** any screen must render from the local DB when offline.

---

## Layered architecture

```
ui/  (Compose)  ──►  domain/usecase  ──►  data/repo  ──►  data/local (Room, source of truth)
                                             │
                                             └──►  data/remote (OkHttp + kotlinx.serialization, throttled)
                                                        ▲
                                          data/sync (WorkManager)
player/  ──►  StreamResolver (configured source)  ──►  Media3 ExoPlayer (per-playback OkHttpDataSource)
```

---

## Screen flow

1. **Home** — recent/popular grid from Room, infinite scroll, pull-to-refresh triggers sync.
2. **Search** — instant local FTS over title/alternative/titles/native + genre/studio/year/type filters.
3. **Detail** — poster, meta, genres, synopsis, episode grid (sub/dub badges), continue-watching.
4. **Player** — ExoPlayer, auto-resolve, quality selector from master playlist, resume position,
   error → re-resolve once → mark episode unavailable.

---

## Sync model

| Job | Trigger | Requests |
|---|---|---|
| Catalog page sync | nightly / manual | bounded pages per run |
| Detail sync | page sync sees the entry changed | 1 per changed series |
| Episode backfill | on detail open, or background, budgeted | 1 per series |

Pacing: a minimum interval between requests per host, a pause when a rate-limit header reports low quota,
and exponential backoff with jitter on 429/403. Room is the source of truth.

---

## Resolver contract

`StreamResolver.resolve(entry): Result<PlayableStream>`

1. Ask the configured source for the playable media URL for the requested title/episode.
2. Return the media URL plus the request headers the device must send for playback.
3. A resolver is enabled only when its configuration is present; a missing configuration fails cleanly
   with "not provisioned" rather than using a placeholder.

Errors: `Dead` (410 / 404), `Blocked` (403), `Network`, `Parse`.

---

## Build

```bash
export ANDROID_HOME=$HOME/Android/Sdk
./gradlew assembleDebug
```
JDK 21 · Gradle 8.11 · AGP 8.7.3 · Kotlin 2.0.21 · compileSdk 35.

Source configuration is supplied by the builder in a git-ignored file and is never committed; see the
README's "Build from source" section.
