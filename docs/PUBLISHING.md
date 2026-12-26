# Publishing a Dr Animo release

The app polls `https://1hp2die.github.io/Dr-Animo/update.json` for version checks and in-app release notes. The landing page at `https://1hp2die.github.io/Dr-Animo/` renders the same document as its version history. Both are generated from GitHub Releases, so a published release reaches installed builds without shipping new code first.

Nothing in `docs/update.json`, the generated blocks in `docs/index.html`, `docs/sitemap.xml`, `docs/download/` or the README's `<!-- release-meta -->`, `<!-- download-table -->` and `<!-- install-commands -->` blocks should be edited by hand.

## 1. Prepare the release

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Add a `Release(...)` entry at the top of `app/src/main/java/com/animo/app/ui/changelog/Changelog.kt` (newest first — `releases.first()` is the version the About screen advertises). Write it from the viewer's side: what changed in the app, not internal endpoints, headers or migrations.
3. Build a signed release APK:

   ```bash
   export ANDROID_HOME=$HOME/Android/Sdk
   ./gradlew :app:assembleRelease
   tools/apk-size.sh app/build/outputs/apk/release/app-release.apk
   ```

   Signing uses `secrets/signing.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) and the keystore it points at. Both are git-ignored; without them the release build is left unsigned instead of failing.
4. Name the upload `Animo-<version>.apk` (for example `Animo-1.12.0.apk`). The feed generator reads the first `.apk` asset on the release and expects `Animo-<version>.apk` as the fallback name.

## 2. Tag and publish

The release body is generated from the changelog, not retyped:

```bash
git tag v1.12.0 && git push origin v1.12.0
gh release create v1.12.0 release/Animo-1.12.0.apk \
  --notes-file <(python3 tools/changelog_to_release_notes.py 1.12.0)
```

`tools/changelog_to_release_notes.py` turns the matching `Release(...)` entry into the feed convention:

```markdown
## Headline
A single sentence a viewer would repeat to a friend.

## Released
26 Nov 2026

## Changes
- NEW: something that did not exist before
- IMPROVED: something that works better now
- FIXED: a bug that used to bite
```

The script also appends install instructions; the feed parser ignores sections it does not recognise. Preview one version with `python3 tools/changelog_to_release_notes.py 1.12.0`, or every version with `--all`.

The publishing tag must be `v<version>` and the tagged commit must carry the new `versionCode` in `app/build.gradle.kts`: the generator reads `versionCode` at the tag and skips releases where it cannot find one.

## 3. What the workflow does

`.github/workflows/update-feed.yml` runs on `release: published`, `edited`, `deleted` and `unpublished`, and can be dispatched manually. It:

1. Checks out the default branch (a release event checks out a detached tag, which cannot be pushed back).
2. Runs `python3 tools/update_feed.py --selftest` to assert the feed size cap.
3. Runs `python3 tools/update_feed.py`, which:
   - reads the GitHub Releases through the API and parses each body for `## Headline`, `## Released` and `- NEW: … / - IMPROVED: … / - FIXED: …` bullets;
   - reads `versionName` / `versionCode` from the tagged `app/build.gradle.kts`;
   - writes `docs/update.json` with only the **last 5 releases** (`MAX_FEED_RELEASES` in `tools/update_feed.py`), plus the full release history into the `<!-- versions -->` block of `docs/index.html`;
   - downloads the latest `.apk` asset, verifies its SHA-256 against the release, and mirrors it to `docs/download/<name>.apk`;
   - regenerates `docs/index.html` blocks (`meta`, `cta`, `sha`, `download-table`, `install-cmds`, `versions`, structured data) and `docs/sitemap.xml`;
   - regenerates the README's release blocks (header version · size line, download table with version/file/mirror/release/sha256, and the `sha256sum` / `adb install` commands) from the same release data.
4. Commits and pushes `docs/update.json`, `docs/index.html`, `docs/sitemap.xml`, `docs/download/` and `README.md` when anything other than the `generated` timestamp moved, with `[skip ci]`.

Useful local checks:

```bash
python3 tools/update_feed.py --selftest   # cap assertion only, no network/tree changes
python3 tools/update_feed.py --dry-run    # print the latest block, sizes and mirror status
```

## Feed and mirror rules

- **Feed size rule:** `docs/update.json` carries only the last 5 releases. The app only needs `latest` to decide whether to prompt and the newest few to show what changed, so the file every installed device downloads stays small. The landing page keeps the full history in HTML; that is where the archive belongs.
- **Download mirror:** the newest APK is copied to `docs/download/<name>.apk` and served by GitHub Pages. A Release asset goes through a signed redirect to `release-assets.githubusercontent.com`, which is slow or throttled on some mobile networks. The generator verifies the sha256 before mirroring, replaces the previous file (only one APK lives in the tree, so the site stays small), and keeps the GitHub URL as the fallback in `update.json.latest.apkUrlGithub`.
- **Failure handling:** a failed APK fetch or a sha256 mismatch skips the mirror without failing the release; the site falls back to the GitHub asset URL.

## In-app side

- `UpdateCenter` fetches `update.json` with a 6-hour cache and compares `versionCode` (integers, never version strings). Failures are silent.
- `UpdatePrompt` shows the in-app notice once per version: headline, changelog, size and a Download APK button. "Later" stores the dismissed version.
- The changelog screen merges newer feed releases above the bundled `Changelog.kt` entries, so older APKs still show what changed in newer builds.
