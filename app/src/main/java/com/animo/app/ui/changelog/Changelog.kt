package com.animo.app.ui.changelog

import com.animo.app.BuildConfig

/**
 * In-app release notes.
 *
 * This is **user-facing copy only** — what a viewer notices when they open the app. Nothing about
 * endpoints, request budgets, headers, keys, migrations or internal architecture belongs here; those
 * live in `research/` and in the commit log. Keep each line short enough to read on one phone line
 * and write it from the user's side of the screen ("Filters run on the device"), never from ours
 * ("FilterSql builds a raw query").
 *
 * Ordering: newest first. [releases.first] is the version the About screen advertises.
 */
enum class ChangeKind { NEW, IMPROVED, FIXED }

data class Change(val kind: ChangeKind, val text: String)

data class Release(
    val version: String,
    val date: String,
    val headline: String,
    val changes: List<Change>,
)

object Changelog {

    val releases: List<Release> = listOf(
        Release(
            version = "1.22.0",
            date = "31 Dec 2026",
            headline = "History is yours to edit now — select, clear and undo — along with searchable Favourites, a pausable YouTube watch history and remembered searches.",
            changes = listOf(
                Change(ChangeKind.NEW, "Long press an episode in Library · History to select it: remove several at once, Select all / Deselect all, and Clear watch history from the top bar after a confirmation"),
                Change(ChangeKind.NEW, "A removed history row can be put back straight away with Undo, in the same place it was in"),
                Change(ChangeKind.NEW, "Long press a series in Library · Watching to remove it from continue watching (it asks first)"),
                Change(ChangeKind.NEW, "Library sort chips: Recent, A–Z or Progress, on both Watching and History"),
                Change(ChangeKind.NEW, "Library history is grouped under Today, Yesterday and date headings like the YouTube app"),
                Change(ChangeKind.NEW, "Favourites: long press a poster to select several, Select all / Deselect all, remove them together after a confirmation and Undo if you change your mind"),
                Change(ChangeKind.NEW, "Favourites got a search box and Recently added / A–Z sort chips"),
                Change(ChangeKind.NEW, "YouTube History: Select all / Deselect all while selecting, and Undo after removing or clearing entries"),
                Change(ChangeKind.NEW, "Pause watch history switch on the YouTube History page — nothing is recorded while it is on"),
                Change(ChangeKind.NEW, "Downloads selection mode now has Select all / Deselect all"),
                Change(ChangeKind.NEW, "Browse remembers your recent searches as chips under the search box — tap one to search again, ✕ to remove it, or Clear"),
                Change(ChangeKind.FIXED, "YouTube messages with an Undo button no longer hide behind the floating mini player"),
                Change(ChangeKind.IMPROVED, "Clearing the Library history keeps you on the History tab when you undo it"),
            ),
        ),
        Release(
            version = "1.21.0",
            date = "31 Dec 2026",
            headline = "Downloads now open season by season — each series gets its own heading with a season tag, and every card shows its episode name instead of repeating the show's name.",
            changes = listOf(
                Change(ChangeKind.IMPROVED, "The Downloads page groups your episodes under each series and season (Blue Box · S1, Blue Box · S2), so two seasons of the same show no longer look like one long identical list"),
                Change(ChangeKind.IMPROVED, "Every download card shows its own episode name and a season · episode tag like S2 · E5, and episodes inside a season are listed in order from the first episode down"),
                Change(ChangeKind.IMPROVED, "A download that is running, waiting or failed sits at the top of its season, so it is never buried under finished episodes"),
                Change(ChangeKind.NEW, "Download section headers show how many episodes and how much space they take, and tapping a header folds the section shut"),
                Change(ChangeKind.NEW, "Long press a download to select several and delete them together, and Clear finished removes every finished download at once after asking"),
                Change(ChangeKind.NEW, "The download sheet now names the episode and shows its season · episode tag instead of the number in the whole list"),
                Change(ChangeKind.NEW, "A series with several seasons gets S1 · S2 · S3 chips above its episode list, so picking a season shows only that season's episodes, ranges and jump box"),
                Change(ChangeKind.FIXED, "Downloaded episodes from a series that numbers each season from 1 now show the right season and episode number instead of the number in the whole list"),
            ),
        ),
        Release(
            version = "1.20.0",
            date = "30 Dec 2026",
            headline = "The YouTube player now looks and feels like the real YouTube app — controls laid over the video, a red edge-to-edge timeline with chapters, a settings sheet for everything, lock screen, later watch in a floating mini player, and a Home button in the drawer.",
            changes = listOf(
                Change(ChangeKind.NEW, "YouTube player controls in the real app’s layout: collapse arrow, play/pause capsule, captions, picture in picture and settings across the top, previous · play/pause · next in the middle, fullscreen bottom-right"),
                Change(ChangeKind.NEW, "Seek bar on the video’s bottom edge, full width, YouTube red — grows while scrubbing and shows a timestamp + chapter name pill as you drag"),
                Change(ChangeKind.NEW, "Chapter markers now load for YouTube videos, so the timeline is split into chapters and the scrub preview names the chapter you land on"),
                Change(ChangeKind.NEW, "Time capsule bottom-left (0:26 / 33:22) — tap to switch between total length and time remaining"),
                Change(ChangeKind.NEW, "Settings is now a bottom sheet with Quality, Playback speed, Captions, Lock screen and More — speed has − slider + and 1x Normal presets, quality has Auto / Higher / Data saver / Advanced, More holds Loop video, background play, music mode, autoplay, shuffle, sleep timer and picture in picture"),
                Change(ChangeKind.NEW, "Lock screen blocks taps on the video and shows Screen locked / Tap to unlock"),
                Change(ChangeKind.NEW, "Landscape mode gets the title and channel name at the top, a Like · Save · Share · More row and a More videos tray with the next video’s thumbnail"),
                Change(ChangeKind.NEW, "Show captions when muted switch turns captions on automatically while muted"),
                Change(ChangeKind.NEW, "Floating square mini player docked bottom-right with always-visible pause and close over a red progress line"),
                Change(ChangeKind.NEW, "Home entry at the top of the navigation drawer"),
                Change(ChangeKind.IMPROVED, "Captions now draw each line in its own small rounded box, left-aligned like the YouTube app"),
                Change(ChangeKind.IMPROVED, "The watch page below the video has rounded top corners that tuck under the player, and tapping the channel avatar or name opens the channel page"),
            ),
        ),
        Release(
            version = "1.19.1",
            date = "30 Dec 2026",
            headline = "Tapping the video now always brings the controls back, even after an Up next video has started.",
            changes = listOf(
                Change(ChangeKind.FIXED, "Tapping the video no longer stops showing the controls after switching to the next video — the tap-to-show wiring stayed tied to the previous video"),
            ),
        ),
        Release(
            version = "1.19.0",
            date = "30 Dec 2026",
            headline = "The YouTube hub gets YouTube’s full toolkit — search filters, playlists, a Library for Watch later and playlists, captions, a queue, autoplay, channel tabs, sharper thumbnails, faster merges and downloads you can control from the notification.",
            changes = listOf(
                Change(ChangeKind.NEW, "Search filters in YouTube — sort by relevance, rating, upload date or views, and filter by upload date, type, duration (under 3, 3–20 or over 20 minutes) and features like Live, 4K, HD, Subtitles, 360°, HDR and VR180"),
                Change(ChangeKind.NEW, "Search suggestions now come from YouTube itself while you type, with your recent searches and local titles mixed in when offline"),
                Change(ChangeKind.NEW, "Channel pages have Home, Videos, Live and Playlists tabs, and a playlist opens to its full video list"),
                Change(ChangeKind.NEW, "A Library page: Watch later with search, newest/oldest sort and multi-select remove, plus your own playlists — create, rename, delete, Play all and remove videos"),
                Change(ChangeKind.NEW, "Save to playlist from any video’s ⋮ menu, alongside Play next and Add to queue"),
                Change(ChangeKind.NEW, "A Queue section in the player panel with remove and clear; Next plays the queue first, then up next"),
                Change(ChangeKind.NEW, "Captions for YouTube videos — pick a track (including auto-generated) in player settings and subtitles show over the video"),
                Change(ChangeKind.NEW, "Autoplay next video, Repeat this video and Shuffle next video switches in the player settings"),
                Change(ChangeKind.NEW, "Don’t recommend channel and Report in the ⋮ menu, and Not interested can be undone straight from the message"),
                Change(ChangeKind.NEW, "History supports multi-select remove, and every video list now has the full YouTube ⋮ menu — Download, Share, Watch later, Love and more"),
                Change(ChangeKind.NEW, "Download notifications have Pause and Cancel (Retry and Delete when failed), and tapping them opens Downloads inside the app"),
                Change(ChangeKind.NEW, "Downloads page has a Pause all / Resume all button, and Settings has Wi-Fi only downloads and Reset Not interested"),
                Change(ChangeKind.NEW, "Downloads of YouTube videos now go up to 1440p and 2160p when the video offers them"),
                Change(ChangeKind.IMPROVED, "YouTube thumbnails now load at up to 1280×720 on cards instead of the small 480×360 file, falling back automatically for older videos"),
                Change(ChangeKind.IMPROVED, "Merging a downloaded video and its audio is now fast — a slow buffer copy made it take minutes, and the merge step shows live percentage progress"),
                Change(ChangeKind.FIXED, "Saved playlists, Watch later, ignored videos and channels survive storage glitches instead of being wiped"),
            ),
        ),
        Release(
            version = "1.18.1",
            date = "29 Dec 2026",
            headline = "The YouTube player has its full screen button back — tap it to rotate the video into immersive full screen, and back leaves full screen first.",
            changes = listOf(
                Change(ChangeKind.NEW, "A Full screen button in the YouTube player — it rotates the video into immersive full screen and hides the system bars; Exit full screen or Back returns to the portrait player"),
                Change(ChangeKind.FIXED, "Back in the YouTube player now leaves full screen before closing the player, and the full screen button is hidden in Music mode where there is no video"),
            ),
        ),
        Release(
            version = "1.18.0",
            date = "29 Dec 2026",
            headline = "The YouTube hub now looks and works like the YouTube app — history page, recent searches and suggestions, a mini player, a Love list and offline downloads — and downloads let you choose where to save and which server to use.",
            changes = listOf(
                Change(ChangeKind.NEW, "A rebuilt YouTube hub with a big featured card and a two-column grid, New badges and durations, and its own Home / Videos / Music / Subscriptions / Love bar"),
                Change(ChangeKind.NEW, "A full YouTube History page: Today and Yesterday groups, All / Watching / Watched chips, search inside history, Share and Remove from the ⋮ menu, and clear-all with a confirmation"),
                Change(ChangeKind.NEW, "Search in YouTube remembers your recent searches and completes what you type, with a fill arrow that copies a suggestion into the box"),
                Change(ChangeKind.NEW, "A mini player keeps the YouTube video docked at the bottom of the hub while you browse"),
                Change(ChangeKind.NEW, "A Love list: heart a video or song from the player or the ⋮ menu, and find them again under Love with Videos and Music filters"),
                Change(ChangeKind.NEW, "Download YouTube videos up to 1080p or audio only as M4A to watch offline — with pause, resume, retry, live progress and a finished notification"),
                Change(ChangeKind.NEW, "YouTube downloads sit on the Downloads page beside downloaded episodes and count towards the same storage total"),
                Change(ChangeKind.NEW, "Home chips for video categories and music moods — Gaming, News, Movies, Cricket, Comedy, Technology, and moods like Relax, Workout, Party and Bollywood"),
                Change(ChangeKind.NEW, "Episode downloads let you choose the save folder, the best server, the quality and Sub or Dub before starting"),
                Change(ChangeKind.IMPROVED, "A failed Up next switch shows its message and a Retry button right over the video in landscape too, and loading shows a progress bar"),
                Change(ChangeKind.IMPROVED, "Search results in YouTube show the channel avatar, and the ⋮ menu offers Download and Add to Love"),
                Change(ChangeKind.FIXED, "A YouTube download that was running when the app closed now carries on instead of quietly pausing for good"),
                Change(ChangeKind.FIXED, "A mismatched or partial network reply can no longer corrupt a YouTube download; the part is fetched again"),
                Change(ChangeKind.FIXED, "Pause and delete on a YouTube download respond right away even while a large file is being saved"),
                Change(ChangeKind.FIXED, "Watching a downloaded YouTube video now records it in History and Continue watching"),
                Change(ChangeKind.FIXED, "The notification's Previous button no longer skips past the player when pressed quickly, and Next with nothing queued no longer jumps 10 seconds ahead"),
                Change(ChangeKind.FIXED, "The background-play switch, Up next and Previous during a switch, and the sleep timer's screen-on state now behave reliably"),
                Change(ChangeKind.FIXED, "Your Love list and YouTube download list survive storage hiccups instead of losing saved items"),
            ),
        ),
        Release(
            version = "1.17.0",
            date = "28 Dec 2026",
            headline = "Series episodes play the right season again, and a saved player link that had expired now refreshes itself instead of playing from another server.",
            changes = listOf(
                Change(ChangeKind.FIXED, "Series episodes no longer jump to Season 1 — each episode now carries its season, and a server that cannot tell which season it is skips the title instead of playing the wrong episode"),
                Change(ChangeKind.FIXED, "An episode whose saved player link had expired with a 'stream being restored' notice now gets a fresh link on its own and plays again instead of dropping to another server"),
                Change(ChangeKind.IMPROVED, "Season 2 and later episodes show their season in the title after a refresh, with titles you saved before updating picking it up on the next refresh or sync"),
            ),
        ),
        Release(
            version = "1.16.0",
            date = "27 Dec 2026",
            headline = "A cleaner Animo: browse by language, genre or country, a new Hindi movies and dramas catalogue that plays, extra servers, and a compact episode list you can mark and select.",
            changes = listOf(
                Change(ChangeKind.NEW, "A new catalogue of Hindi movies and dramas — series play episode by episode in the same player, with resume and Continue watching"),
                Change(ChangeKind.NEW, "An Asian drama catalogue with full episode lists; switch it on from Providers (catalogue only for now)"),
                Change(ChangeKind.NEW, "A dedicated Movies & TV page with a Movies / Series switch, reachable from See all on the Home shelf"),
                Change(ChangeKind.NEW, "A Dramas category that puts every drama series in one list"),
                Change(ChangeKind.NEW, "Filter Browse by type, language, genre, year or production country — country and audio language are separate, so a Korean drama dubbed in Hindi shows under both"),
                Change(ChangeKind.NEW, "More servers when the main one has no match: VixSrc for films and series, and ReAnime, AnimEgg and AniZone for anime"),
                Change(ChangeKind.NEW, "Search also looks online when what you typed is not in your list yet, so newer titles show up straight away"),
                Change(ChangeKind.NEW, "A title whose poster was missing now finds its artwork instead of showing a blank card"),
                Change(ChangeKind.NEW, "A compact episode list with 1–50 ranges, Go to episode and newest-first order — and on longer series the playing episode moves to the top so the next one is right there"),
                Change(ChangeKind.NEW, "Long-press an episode to mark it watched, mark all up to here, or download the next 5 — or select several and mark or download them together"),
                Change(ChangeKind.NEW, "A Library split into Watching and History with minutes left on every resume row, and All / A–Z sort on History and Favourites"),
                Change(ChangeKind.NEW, "Schedule splits each day into Aired and Up next, with a countdown to the next episode and a play button once it has aired"),
                Change(ChangeKind.IMPROVED, "A cleaner look across Home, Browse, title pages, Schedule, Favourites, Library and Settings, with a shorter menu that no longer repeats the bottom tabs"),
                Change(ChangeKind.IMPROVED, "Audio choices on a title are spelled out — Japanese · Sub, English · Dub, Hindi — instead of just SUB / DUB"),
                Change(ChangeKind.IMPROVED, "Drama titles fill in their genres, description, audio language and origin country — right after a sync and overnight"),
                Change(ChangeKind.IMPROVED, "A fresh sync gets through far more of the films and series catalogue in one go, and Movies & TV refreshes more titles per sync"),
                Change(ChangeKind.IMPROVED, "Language chips spell out their names — Thai, Turkish, Spanish, Arabic and more — instead of showing a code"),
                Change(ChangeKind.FIXED, "Back now closes the menu instead of leaving the app"),
                Change(ChangeKind.FIXED, "Some films and series now play in an extra stream format, and streams that hand out a one-time pass open instead of failing"),
                Change(ChangeKind.FIXED, "A server that answered with a promo clip instead of the film no longer plays it — the app moves on to the next server"),
                Change(ChangeKind.FIXED, "A dub and its origin country no longer overwrite each other, so a Hindi dub of a Korean show is no longer listed as Korean audio"),
            ),
        ),
        Release(
            version = "1.15.0",
            date = "26 Dec 2026",
            headline = "YouTube inside Animo — search, watch and listen with no account — and a new Movies & TV catalogue with one more stream server.",
            changes = listOf(
                Change(ChangeKind.NEW, "A YouTube hub in the drawer: search videos, songs and channels, and watch right inside the app — no account, no sign-in"),
                Change(ChangeKind.NEW, "YouTube Home with Continue watching and your recent history, plus a suggestions feed that fills itself even without subscriptions"),
                Change(ChangeKind.NEW, "YouTube videos play in the native player in quality up to 1080p, at speeds 0.5x–2x, with Music mode for audio-only listening"),
                Change(ChangeKind.NEW, "Up next grid under a video and a Play next row, so you can keep watching without going back to search"),
                Change(ChangeKind.NEW, "Background play keeps YouTube audio going when you leave the app or lock the screen, with a sleep timer that stops it after a set time"),
                Change(ChangeKind.NEW, "The media notification now carries play/pause, previous and next video, ±10 seconds and the system seek bar"),
                Change(ChangeKind.NEW, "A Movies & TV catalogue on Home: popular, new and top-rated films and series, with episode lists and a dedicated provider entry"),
                Change(ChangeKind.NEW, "A new stream server for movies, series and anime — extra sources with language audio and subtitles when the main server has no match"),
                Change(ChangeKind.IMPROVED, "Changing YouTube quality or Music mode keeps your place instead of restarting the video"),
                Change(ChangeKind.IMPROVED, "The YouTube player page now matches the film and anime player: same top bar, meta pills, settings sheet and evenly sized overlay chips"),
                Change(ChangeKind.FIXED, "Skip intro and Skip recap no longer stack on top of each other or cover the subtitles — one chip shows at the top, and it jumps straight past the intro"),
            ),
        ),
        Release(
            version = "1.14.0",
            date = "18 Dec 2026",
            headline = "A rebuilt title page, playback settings right on the page, and two more stream sources.",
            changes = listOf(
                Change(ChangeKind.NEW, "Redesigned title page — full-width backdrop, rating, year and kind chips, a clear Play / Resume button and episode cards"),
                Change(ChangeKind.NEW, "Playback settings right inside the player: quality, servers, audio, subtitles, speed and sleep"),
                Change(ChangeKind.NEW, "A Servers tab in the player menu lists every source and the languages it carries, with empty servers hidden"),
                Change(ChangeKind.NEW, "Two more stream sources — films and series from VidZee and anime from VidNest — so a title still plays when its main source has no match"),
                Change(ChangeKind.IMPROVED, "The inline player fills the area right up to the status bar and carries a back, title, favourite and settings row"),
                Change(ChangeKind.IMPROVED, "Check again and refresh on a title show progress, re-fetch for real and confirm when they finish"),
                Change(ChangeKind.FIXED, "Some streams that wrapped their video segments in PNG now play instead of failing"),
            ),
        ),
        Release(
            version = "1.13.0",
            date = "16 Dec 2026",
            headline = "More ways to watch: extra playback servers, category shortcuts on Home, and one refresh that updates every catalogue.",
            changes = listOf(
                Change(ChangeKind.NEW, "Extra playback servers for films and series — with multi-language audio and subtitles — so a title still plays when its main server is down"),
                Change(ChangeKind.NEW, "A new server for anime, adding extra sources and languages to the server menu"),
                Change(ChangeKind.NEW, "Home category shortcuts: Anime, Dubbed [EN], Hindi [Anime], Movies, Movies [HI] and Categories, which opens the genre chooser"),
                Change(ChangeKind.IMPROVED, "Pull down on Home or tap Sync now in the drawer to refresh every enabled catalogue — anime, Hindi and films — in one go"),
                Change(ChangeKind.IMPROVED, "The Hindi catalogue now picks up newly added titles on every sync, not only the first one"),
                Change(ChangeKind.IMPROVED, "A server that does not have a title now says so instead of playing a different film with a similar name"),
                Change(ChangeKind.IMPROVED, "The server menu names each extra server and lists the languages it really carries"),
                Change(ChangeKind.FIXED, "Some film and series episode lists failed to load even though the title page worked"),
            ),
        ),
        Release(
            version = "1.12.0",
            date = "26 Nov 2026",
            headline = "Films and series from the second catalogue play again when their player link has expired.",
            changes = listOf(
                Change(ChangeKind.FIXED, "A film or episode that showed an error instead of playing now re-reads a working link on its own and starts"),
                Change(ChangeKind.FIXED, "Search, episode lists and the nightly sync work again on the films-and-series catalogue"),
                Change(ChangeKind.IMPROVED, "The player keeps working on titles you added days ago, without deleting and re-adding them"),
            ),
        ),
        Release(
            version = "1.11.0",
            date = "21 Nov 2026",
            headline = "A Providers page: see what each catalogue carries, and decide which ones sync on their own.",
            changes = listOf(
                Change(ChangeKind.NEW, "A Providers page: every catalogue, what it carries — anime, films, series — and which servers it plays from"),
                Change(ChangeKind.NEW, "Each provider has its own Auto / Manual / Off switch. Off stops it fetching entirely and leaves its titles where they are"),
                Change(ChangeKind.NEW, "Filter by kind — Anime, Movie or Series — and by language, so a Hindi film and a Japanese series stop looking the same in the grid"),
                Change(ChangeKind.IMPROVED, "The nightly sync only touches the providers you left on Auto, and one failing no longer stops the rest"),
                Change(ChangeKind.IMPROVED, "Film and series titles now carry a language, so they can be found by it"),
                Change(ChangeKind.NEW, "History lists every episode you watched, each with its own progress bar and how long ago — not one row per show"),
                Change(ChangeKind.FIXED, "A series from the films catalogue showed a single episode: the whole season is listed now, and every episode plays its own stream"),
            ),
        ),
        Release(
            version = "1.10.0",
            date = "20 Nov 2026",
            headline = "A second catalogue of films and series — and Hindi that works again.",
            changes = listOf(
                Change(ChangeKind.NEW, "A second catalogue of films and series — Tamil, Telugu, Hindi and more — searchable and filterable with everything else"),
                Change(ChangeKind.NEW, "Its titles play in the same player, with resume, subtitles and downloads"),
                Change(ChangeKind.NEW, "Settings shows how many titles it has, with its own Sync button and a live page counter"),
                Change(ChangeKind.IMPROVED, "Hindi sync now shows its progress from the first second instead of looking stuck"),
                Change(ChangeKind.IMPROVED, "When a site refuses to answer, the app tries the browser route before giving up, and says which route failed"),
                Change(ChangeKind.FIXED, "Last sync is now recorded for every sync — from the drawer, pull-to-refresh or the nightly job — not only while Settings was open"),
                Change(ChangeKind.FIXED, "The Hindi catalogue syncs again — 1,700+ titles on the first run — and its episodes play, with resume and the SUB / HINDI tags"),
            ),
        ),
        Release(
            version = "1.9.0",
            date = "19 Nov 2026",
            headline = "Smoother everywhere, and SUB/DUB that finally switches what you are watching.",
            changes = listOf(
                Change(ChangeKind.IMPROVED, "Screen changes glide instead of sliding: a little spring, a little depth"),
                Change(ChangeKind.IMPROVED, "The video opens on a title page with a smooth grow instead of the page jumping down"),
                Change(ChangeKind.IMPROVED, "Episode rows move into place instead of snapping when progress and new episodes arrive"),
                Change(ChangeKind.IMPROVED, "SUB/DUB is shown on every episode row, accented on the track that row will really play"),
                Change(ChangeKind.FIXED, "With a video already playing on the title page, tapping SUB or DUB only moved the chip; it now switches the audio and keeps your place"),
                Change(ChangeKind.FIXED, "DUB really plays the English track: the first server ignored the choice and always opened the original audio"),
                Change(ChangeKind.FIXED, "The buttons only appear for audio the episode actually has, and they follow the player instead of drifting from it"),
                Change(ChangeKind.FIXED, "Changing episode no longer carries a language the new episode does not have, which could start it in the wrong audio or not at all"),
            ),
        ),
        Release(
            version = "1.8.0",
            date = "19 Nov 2026",
            headline = "Every genre on a title page is now a shortcut, and a sleep timer that puts the phone to sleep.",
            changes = listOf(
                Change(ChangeKind.NEW, "Tap a genre on any title page to see everything else in it, already filtered"),
                Change(ChangeKind.IMPROVED, "Back from a genre returns to the title you came from, not to the top of the app"),
                Change(ChangeKind.IMPROVED, "The sleep timer runs on the clock: pausing the video no longer pauses the countdown"),
                Change(ChangeKind.IMPROVED, "When the timer runs out the episode is stopped, not paused, and the phone is left free to go to sleep"),
                Change(ChangeKind.FIXED, "The sleep timer keeps running through a rotation or a trip to picture-in-picture; it used to vanish while the episode kept playing"),
                Change(ChangeKind.FIXED, "The sleep menu shows the real time left instead of the time you picked"),
                Change(ChangeKind.FIXED, "Tapping the same length again restarts the countdown instead of doing nothing"),
                Change(ChangeKind.FIXED, "Stop at end of episode no longer stays armed after the episode has finished"),
            ),
        ),
        Release(
            version = "1.7.2",
            date = "19 Nov 2026",
            headline = "A polish pass: downloads that tell the truth, a player that stays put, a schedule that keeps up.",
            changes = listOf(
                Change(ChangeKind.FIXED, "A download whose file was deleted from the phone now says so and offers retry, instead of doing nothing"),
                Change(ChangeKind.FIXED, "A phone that is out of space no longer makes the app try the same episode on every server in turn"),
                Change(ChangeKind.FIXED, "Long episodes no longer stop halfway through and start over"),
                Change(ChangeKind.FIXED, "An episode no longer looks finished when half of it was never downloaded"),
                Change(ChangeKind.FIXED, "Downloaded subtitles keep their own file type, so they open in other players too"),
                Change(ChangeKind.FIXED, "Screen brightness stays where you set it after locking the player"),
                Change(ChangeKind.FIXED, "Playback speed stays put when you change episode"),
                Change(ChangeKind.FIXED, "Subtitles keep time with the picture instead of stuttering the video"),
                Change(ChangeKind.FIXED, "An episode turns to Out the moment it airs, and the schedule follows midnight and your phone's 12/24-hour setting"),
                Change(ChangeKind.FIXED, "A quick double tap on the heart no longer loses a favourite"),
                Change(ChangeKind.FIXED, "Back closes the player on the first press, and a stray second tap no longer closes the app"),
                Change(ChangeKind.IMPROVED, "Downloads save their progress far less often, so they are lighter on the battery"),
                Change(ChangeKind.IMPROVED, "Settings no longer shows a bottom bar with nothing selected, and Support has its own icon"),
            ),
        ),
        Release(
            version = "1.7.1",
            date = "18 Nov 2026",
            headline = "Our Telegram channel moved.",
            changes = listOf(
                Change(ChangeKind.IMPROVED, "Support page links to the new Telegram channel, @dr_animo_apk"),
            ),
        ),
        Release(
            version = "1.7.0",
            date = "18 Nov 2026",
            headline = "Download and watch offline, a weekly airing schedule, favourites and your own colours.",
            changes = listOf(
                Change(ChangeKind.NEW, "Download episodes and watch them offline: pick languages, subtitles and any quality the servers have"),
                Change(ChangeKind.NEW, "Download SUB and DUB (or Hindi) of the same episode in one go"),
                Change(ChangeKind.NEW, "Downloads page with progress, speed and time left; open any finished episode in VLC or another player"),
                Change(ChangeKind.NEW, "Change a download's server, and a failed server hands over to the next one by itself"),
                Change(ChangeKind.NEW, "Episodes play right on the title page; go full screen when you want, or turn on auto full screen in Settings"),
                Change(ChangeKind.NEW, "Schedule tab: what airs each day this week, in your time zone, with Airing today on Home"),
                Change(ChangeKind.NEW, "Favourites: tap the heart on any title, find them in their own tab and on Home"),
                Change(ChangeKind.NEW, "New episodes of airing shows and favourites are picked up quietly in the background"),
                Change(ChangeKind.NEW, "Six accent colours and a pure black mode for OLED screens"),
                Change(ChangeKind.NEW, "More servers and languages, including Hindi, with skip intro, up next and screen lock in the player"),
                Change(ChangeKind.NEW, "Support Animo page in the drawer: Telegram channel and crypto tips"),
                Change(ChangeKind.IMPROVED, "Smoother screen changes, tab and drawer animations"),
                Change(ChangeKind.IMPROVED, "Play and skip buttons sit in the exact middle of the player, and subtitles stay clear of the controls"),
                Change(ChangeKind.IMPROVED, "Settings moved to the drawer to make room for Schedule and Favourites"),
            ),
        ),
        Release(
            version = "1.6.0",
            date = "17 Nov 2026",
            headline = "Subtitles you can read: bring your own file, restyle it, keep the look.",
            changes = listOf(
                Change(ChangeKind.NEW, "Load your own subtitle file from the phone — SRT, VTT or ASS"),
                Change(ChangeKind.NEW, "Find subtitles online for the episode you are watching — matched to the title and episode number, in a dozen languages"),
                Change(ChangeKind.NEW, "Or paste a link to a subtitle file and it plays straight away"),
                Change(ChangeKind.NEW, "Subtitle look: text colour, size, outline, shadow, background, alignment and height on screen"),
                Change(ChangeKind.NEW, "Subtitle presets — seven ready-made looks, plus save your own"),
                Change(ChangeKind.IMPROVED, "Subtitles you already had in a stream now use the same styling, and the picker remembers your choice for the next episode"),
                Change(ChangeKind.IMPROVED, "Subtitles get out of the way of the controls while you are scrubbing"),
            ),
        ),
        Release(
            version = "1.5.0",
            date = "17 Nov 2026",
            headline = "The player is a real player now: episodes, quality, speed and a sleep timer.",
            changes = listOf(
                Change(ChangeKind.NEW, "Episode list inside the player — open it from the top bar and jump to any episode without leaving playback"),
                Change(ChangeKind.NEW, "Quality picker with the renditions this stream actually offers, not just \"Auto\""),
                Change(ChangeKind.NEW, "Playback speed from 0.5x to 2x, kept when you change episode"),
                Change(ChangeKind.NEW, "Sleep timer — 15/30/45/60 minutes, or stop at the end of the episode"),
                Change(ChangeKind.NEW, "Audio and subtitle track picker for streams that carry more than one"),
                Change(ChangeKind.IMPROVED, "Episode list on a detail page shows your progress and what you already finished"),
                Change(ChangeKind.IMPROVED, "Resume goes straight to where you stopped in that episode"),
            ),
        ),
        Release(
            version = "1.3.0",
            date = "17 Nov 2026",
            headline = "Home rebuilt around shelves, and a warmer, easier-to-read look.",
            changes = listOf(
                Change(ChangeKind.NEW, "Home is now shelves — continue watching, new Hindi dubs, recently updated and top rated"),
                Change(ChangeKind.NEW, "Hindi titles have their own row, so the English catalogue is no longer buried"),
                Change(ChangeKind.NEW, "A Hindi tag on every Hindi poster, and one tap to browse only Hindi"),
                Change(ChangeKind.IMPROVED, "Titles now sit under the poster instead of on top of the artwork, so long names are readable"),
                Change(ChangeKind.IMPROVED, "A warmer light theme, with text that stays readable over every poster"),
                Change(ChangeKind.IMPROVED, "The home banner blends into the page and shows how much of the catalogue is Hindi"),
                Change(ChangeKind.IMPROVED, "Genre shortcuts in the drawer are now the popular ones instead of odd stray names"),
                Change(ChangeKind.IMPROVED, "Syncing is now a few seconds instead of minutes, and it only fetches what actually changed"),
                Change(ChangeKind.IMPROVED, "Finished shows are no longer re-downloaded — they play straight from your device"),
                Change(ChangeKind.FIXED, "Hindi movie posters that never appeared now show up"),
                Change(ChangeKind.FIXED, "Thousands of Hindi titles had no artwork — most of them now show their poster"),
            ),
        ),
        Release(
            version = "1.2.0",
            date = "17 Nov 2026",
            headline = "Hindi dub is here: 2,900+ titles, playing inside the app.",
            changes = listOf(
                Change(ChangeKind.NEW, "Hindi dub catalogue — 2,900+ series and movies, synced to your device"),
                Change(ChangeKind.NEW, "\"Hindi dub only\" filter, and a Hindi shortcut in the side drawer"),
                Change(ChangeKind.NEW, "Hindi titles play in the same player, with the same resume and history"),
                Change(ChangeKind.IMPROVED, "Sync Hindi from Settings shows progress page by page"),
                Change(ChangeKind.IMPROVED, "Episode lists for Hindi titles open instantly instead of resolving the whole season first"),
                Change(ChangeKind.FIXED, "Hindi streams that used to fail to load on some networks now play"),
            ),
        ),
        Release(
            version = "1.1.0",
            date = "17 Nov 2026",
            headline = "A full navigation overhaul: browse, search and filter in one place.",
            changes = listOf(
                Change(ChangeKind.NEW, "Bottom navigation — Home, Browse, Library and Settings, one tap apart"),
                Change(ChangeKind.NEW, "A side drawer with your catalogue stats, genre shortcuts and a one-tap sync"),
                Change(ChangeKind.NEW, "Search and filters together: genre, year, type, status, audio and A–Z"),
                Change(ChangeKind.NEW, "Right-edge A–Z rail — tap a letter, or drag down the list to scrub"),
                Change(ChangeKind.NEW, "Continue watching moved into Library, next to your full watch history"),
                Change(ChangeKind.NEW, "Light and dark themes, or follow your phone"),
                Change(ChangeKind.IMPROVED, "Filtering is instant — it runs on your device, no waiting on the network"),
                Change(ChangeKind.IMPROVED, "New Dr. Animo look, from the launcher icon to the home banner"),
                Change(ChangeKind.IMPROVED, "Home shows the whole catalogue count and a cleaner header"),
                Change(ChangeKind.FIXED, "Fixed a startup crash that could hit right after installing"),
                Change(ChangeKind.FIXED, "Fixed episodes that refused to play on some networks"),
            ),
        ),
        Release(
            version = "1.0.0",
            date = "16 Nov 2026",
            headline = "The first release: 9,400+ series, stored on your device.",
            changes = listOf(
                Change(ChangeKind.NEW, "Browse 9,400+ series with the catalogue saved offline"),
                Change(ChangeKind.NEW, "Episode lists with SUB and DUB audio where available"),
                Change(ChangeKind.NEW, "Built-in player with quality switching and resume"),
                Change(ChangeKind.NEW, "Search by title, romaji or native name"),
            ),
        ),
    )

    /** The release the About screen advertises — the one this build ships with. */
    val current: Release = releases.first()

    /**
     * True when this build's changelog has not been opened yet, i.e. the About row should show a
     * "New" tag. First install (`seen == null`) counts as unseen: the user has genuinely never read
     * these notes.
     */
    fun isUnseen(seen: String?): Boolean = seen != BuildConfig.VERSION_NAME

    /** Version to persist once the notes have been opened. */
    val seenMarker: String get() = BuildConfig.VERSION_NAME
}
