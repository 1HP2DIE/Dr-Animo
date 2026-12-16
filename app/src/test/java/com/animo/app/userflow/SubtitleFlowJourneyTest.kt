package com.animo.app.userflow

import com.animo.app.download.DownloadEngine
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamSubtitle
import com.animo.app.player.StreamTracks
import com.animo.app.subtitle.CueAlignment
import com.animo.app.subtitle.SubtitleBackground
import com.animo.app.subtitle.SubtitleFile
import com.animo.app.subtitle.SubtitleFiles
import com.animo.app.subtitle.SubtitleParser
import com.animo.app.subtitle.SubtitlePreset
import com.animo.app.subtitle.SubtitleStyle
import com.animo.app.subtitle.SubtitleStyleLimits
import com.animo.app.subtitle.SubtitleStyles
import com.animo.app.subtitle.activeAt
import com.animo.app.subtitle.online.OnlineSubtitleRepository
import com.animo.app.subtitle.online.SubtitleLanguages
import com.animo.app.subtitle.online.SubtitleQuery
import com.animo.app.subtitle.online.SubtitleResult
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Journey 5 — subtitles end to end.
 *
 * Source side-car tracks → local file → online match → user style is persisted across restarts →
 * the track the viewer picked is carried to the next episode (or falls back to the source default).
 */
class SubtitleFlowJourneyTest {

    private val trackJson = """
        {"tracks":[
          {"file":"https://cdn.invalid/subtitles/track_0_CR_English_eng.ass","label":"English (CR English)","kind":"captions","default":true,"styled":true},
          {"file":"https://cdn.invalid/subtitles/track_0_CR_English_eng.vtt","label":"English (CR English)","kind":"captions"},
          {"file":"https://cdn.invalid/subtitles/track_1_CR_English_eng.ass","label":"English (Forced)","kind":"captions"},
          {"file":"https://cdn.invalid/subtitles/track_1_CR_English_eng.vtt","label":"English (Forced)","kind":"captions"},
          {"file":"https://cdn.invalid/subtitles/track_2_Spanish_spa.vtt","label":"Spanish","kind":"captions"},
          {"file":"https://cdn.invalid/preview/thumbnails.vtt","kind":"thumbnails"}
        ]}
    """.trimIndent()

    private val srt = "1\n00:00:01,000 --> 00:00:02,500\nHello from the episode\n\n2\n00:00:03,000 --> 00:00:04,000\nSecond line\n"
    private val vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHola\n"
    private val ass = """
        [Script Info]
        Title: Test

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        Dialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,{\an9}Top line\Nwith break
    """.trimIndent()

    // ---------------------------------------------------------------- tracks + auto pick

    @Test
    fun `side-car tracks parse dedupe and auto pick for sub and dub`() {
        val parsed = StreamTracks.parse(trackJson)

        assertEquals("https://cdn.invalid/preview/thumbnails.vtt", parsed.previewVtt)
        assertEquals(3, parsed.subtitles.size)

        val english = parsed.subtitles.first()
        assertEquals("English (CR English)", english.label)
        // The ASS copy is styled; the VTT copy is what the app draws with its own style.
        assertTrue(english.url.endsWith("_eng.vtt"))
        assertTrue(english.isDefault)
        assertEquals("eng", english.language)
        assertFalse(english.forced)

        val forced = parsed.subtitles.first { it.label == "English (Forced)" }
        assertTrue(forced.forced)
        assertTrue(forced.url.endsWith(".vtt"))

        // A dub gets only signs & songs; a full English track over a dub is noise.
        assertEquals("English (CR English)", StreamTracks.autoPick(parsed.subtitles, dub = false)?.label)
        assertEquals("English (Forced)", StreamTracks.autoPick(parsed.subtitles, dub = true)?.label)

        val fullOnly = parsed.subtitles.filterNot { it.forced }
        assertNull(StreamTracks.autoPick(fullOnly, dub = true))
        assertNull(StreamTracks.autoPick(emptyList(), dub = false))

        // Download defaults follow the same rule, so the download sheet preselects the right track.
        val engine = DownloadEngine(OkHttpClient())
        val subStream = testStream(audio = AudioTrack.SUB, container = StreamContainer.PROGRESSIVE, subtitles = parsed.subtitles)
        val dubStream = subStream.copy(audio = AudioTrack.DUB)
        assertEquals("English (CR English)", engine.defaultSubtitle(subStream))
        assertEquals("English (Forced)", engine.defaultSubtitle(dubStream))
        assertNull(engine.defaultSubtitle(subStream.copy(subtitles = emptyList())))

        // Garbage from a changed source is an empty answer, not a crash.
        assertEquals(emptyList<StreamSubtitle>(), StreamTracks.parse("not json at all").subtitles)
        assertNull(StreamTracks.parse("{}").previewVtt)
    }

    // ---------------------------------------------------------------- stream vs local vs online

    @Test
    fun `a stream track, a local file and an online match all become cues`() = runBlocking {
        val parsed = StreamTracks.parse(trackJson)

        // ---- 1. stream side-car track (Spanish) selected instead of the default English
        val spanish = parsed.subtitles.first { it.label == "Spanish" }
        val streamCues = SubtitleParser.parse("track_2_Spanish_spa.vtt", vtt)
        assertTrue(spanish.url.endsWith("_spa.vtt"))
        assertEquals(1, streamCues.size)
        assertEquals("Hola", streamCues.single().text)
        assertEquals(listOf("Hola"), streamCues.activeAt(1_500L).map { it.text })
        assertTrue(streamCues.activeAt(2_500L).isEmpty())

        // ---- 2. a local file (ZIP with a season pack): the watched episode's file wins
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { archive ->
                archive.putNextEntry(ZipEntry("readme.txt"))
                archive.write("notes".toByteArray())
                archive.closeEntry()
                archive.putNextEntry(ZipEntry("Frieren.S01E01.srt"))
                archive.write("1\n00:00:01,000 --> 00:00:02,000\nWrong episode\n".toByteArray())
                archive.closeEntry()
                archive.putNextEntry(ZipEntry("Frieren.S01E05.srt"))
                archive.write(srt.toByteArray())
                archive.closeEntry()
            }
        }.toByteArray()
        val local = SubtitleFiles.decodePayload(zip, "Frieren.zip", preferEpisode = 5)
        assertNotNull(local)
        assertEquals("Frieren.S01E05.srt", local!!.name)
        val localCues = SubtitleParser.parse(local.name, local.content)
        assertEquals(listOf("Hello from the episode", "Second line"), localCues.map { it.text })
        assertEquals(listOf("Hello from the episode"), localCues.activeAt(1_500L).map { it.text })

        // ASS files from the wild keep their timing and break, and drop styling overrides.
        val assCues = SubtitleParser.parse("show.ass", ass)
        assertEquals(1, assCues.size)
        assertEquals("Top line\nwith break", assCues.single().text)
        assertEquals(1_000L, assCues.single().startMs)
        assertEquals(2_500L, assCues.single().endMs)
        assertEquals(CueAlignment.END, assCues.single().alignment)

        // Plain bytes without an extension still become a usable subtitle file.
        val plain = SubtitleFiles.decodePayload(srt.toByteArray(), "episode-sub")
        assertNotNull(plain)
        assertEquals("episode-sub.srt", plain!!.name)

        // ---- 3. online match: one source answers, one is down, junk is rejected
        val englishLang = SubtitleLanguages.of("English")
        val spanishLang = SubtitleLanguages.of("spanish") // alias table
        assertEquals("en", englishLang.code)
        assertEquals("es", spanishLang.code)

        val sourceCat = FakeOnlineSubtitleSource(
            id = "cat",
            name = "SubtitleCat",
            results = listOf(
                SubtitleResult(
                    id = "good-en",
                    sourceId = "cat",
                    sourceName = "SubtitleCat",
                    title = "Frieren.Beyond.Journeys.End.S01E05.1080p.WEB-DL",
                    language = englishLang,
                    format = "srt",
                    downloadRef = "https://subs.invalid/good-en",
                ),
                SubtitleResult(
                    id = "wrong-episode",
                    sourceId = "cat",
                    sourceName = "SubtitleCat",
                    title = "Frieren.Beyond.Journeys.End.S01E02.1080p.WEB-DL",
                    language = englishLang,
                    format = "srt",
                    downloadRef = "https://subs.invalid/wrong-ep",
                ),
                SubtitleResult(
                    id = "wrong-show",
                    sourceId = "cat",
                    sourceName = "SubtitleCat",
                    title = "Pokemon.S16E05.1080p.WEB-DL",
                    language = englishLang,
                    format = "srt",
                    downloadRef = "https://subs.invalid/wrong-show",
                ),
                SubtitleResult(
                    id = "good-es",
                    sourceId = "cat",
                    sourceName = "SubtitleCat",
                    title = "Frieren.Beyond.Journeys.End.S01E05.Spanish",
                    language = spanishLang,
                    format = "srt",
                    downloadRef = "https://subs.invalid/good-es",
                ),
            ),
            payload = SubtitleFile("Frieren.S01E05.srt", srt),
        )
        val sourceDown = FakeOnlineSubtitleSource(
            id = "subdl",
            name = "SubDL",
            fail = true,
        )
        val online = OnlineSubtitleRepository(
            client = OkHttpClient(),
            sources = listOf(sourceCat, sourceDown),
        )
        val query = SubtitleQuery(
            titles = listOf("Frieren: Beyond Journey's End", "Sousou no Frieren"),
            episode = 5,
            year = 2023,
            malId = "52991",
            aniListId = "154587",
        )
        assertEquals("Frieren: Beyond Journey's End 5", query.freeText())
        assertEquals(
            "Frieren: Beyond Journey's End",
            SubtitleQuery(titles = listOf("Frieren: Beyond Journey's End"), episode = 5, isMovie = true).freeText(),
        )

        val report = online.search(query, preferredLanguages = listOf("en", "hi", "ja"))

        assertEquals(1, report.failedSources)
        assertEquals(1, sourceCat.searches)
        assertEquals(1, sourceDown.searches)
        assertEquals(query, sourceCat.lastQuery)
        assertTrue(report.results.isNotEmpty())
        // Rejected candidates never reach the picker.
        assertFalse(report.results.any { it.id == "wrong-episode" })
        assertFalse(report.results.any { it.id == "wrong-show" })
        // Preferred language first, episode match, and the user sees what the match really is.
        val first = report.results.first()
        assertEquals("en", first.language.code)
        assertEquals("srt", first.format)
        assertEquals("Frieren.Beyond.Journeys.End.S01E05.1080p.WEB-DL", first.title)
        assertTrue(report.results.any { it.language.code == "es" })

        // Downloading the chosen result gives a file the app's parser can draw.
        val downloaded = online.download(first)
        assertEquals(1, sourceCat.downloads)
        assertEquals(srt, downloaded.content)
        assertEquals(2, SubtitleParser.parse(downloaded.name, downloaded.content).size)

        // Every source down is still an empty result set, not a crash.
        val allDown = OnlineSubtitleRepository(
            client = OkHttpClient(),
            sources = listOf(
                FakeOnlineSubtitleSource("a", "A", fail = true),
                FakeOnlineSubtitleSource("b", "B", fail = true),
            ),
        )
        val empty = allDown.search(query, preferredLanguages = listOf("en"))
        assertTrue(empty.results.isEmpty())
        assertEquals(2, empty.failedSources)
    }

    // ---------------------------------------------------------------- style persists

    @Test
    fun `subtitle style and presets persist across a restart and clamp corrupt values`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        val boxed = SubtitleStyles.builtInPresets.first { it.id == "boxed" }
        val chosen = boxed.style.copy(
            sizeScale = 1.35f,
            outlineWidth = 1.5f,
            bold = true,
            letterSpacing = 0.04f,
            bottomPaddingPercent = 14f,
            alignment = CueAlignment.END,
        )

        // Save (what SubtitlePreferences does) then reload in a new process.
        val savedStyle = json.encodeToString(chosen)
        val restored = SubtitleStyleLimits.sanitize(json.decodeFromString<SubtitleStyle>(savedStyle))
        assertEquals(chosen, restored)
        assertEquals(SubtitleBackground.BOX, restored.background)
        assertTrue(restored.bold)
        assertEquals(CueAlignment.END, restored.alignment)
        assertEquals(1.35f, restored.sizeScale, 0.0001f)

        // A preset the viewer saved survives too, and its style is clamped on the way back in.
        val custom = SubtitlePreset(
            id = "custom-1700000000000",
            name = "Big outlined",
            style = SubtitleStyle(
                sizeScale = 9f,
                outlineWidth = -4f,
                backgroundOpacity = 3f,
                bottomPaddingPercent = 400f,
                letterSpacing = 4f,
                lineHeight = 9f,
                maxLines = 99,
            ),
        )
        val savedPresets = json.encodeToString(listOf(custom) + SubtitleStyles.builtInPresets)
        val restoredPresets = json.decodeFromString<List<SubtitlePreset>>(savedPresets)
            .map { it.copy(style = SubtitleStyleLimits.sanitize(it.style)) }
        assertEquals(listOf(custom.id) + SubtitleStyles.builtInPresets.map { it.id }, restoredPresets.map { it.id })
        val clean = restoredPresets.first().style
        assertEquals(SubtitleStyleLimits.SIZE_MAX, clean.sizeScale, 0.0001f)
        assertEquals(SubtitleStyleLimits.OUTLINE_MIN, clean.outlineWidth, 0.0001f)
        assertEquals(SubtitleStyleLimits.OPACITY_MAX, clean.backgroundOpacity, 0.0001f)
        assertEquals(SubtitleStyleLimits.BOTTOM_MAX, clean.bottomPaddingPercent, 0.0001f)
        assertEquals(SubtitleStyleLimits.LETTER_SPACING_MAX, clean.letterSpacing, 0.0001f)
        assertEquals(2f, clean.lineHeight, 0.0001f)
        assertEquals(SubtitleStyleLimits.MAX_LINES_MAX, clean.maxLines)

        // A corrupt stored string falls back to the default look instead of crashing the player.
        val corrupt = runCatching { json.decodeFromString<SubtitleStyle>("{not json") }
            .map { SubtitleStyleLimits.sanitize(it) }
            .getOrDefault(SubtitleStyles.Default)
        assertEquals(SubtitleStyles.Default, corrupt)

        // Built-in presets remain valid and distinguishable from each other.
        SubtitleStyles.builtInPresets.forEach { preset ->
            assertEquals(preset.style, SubtitleStyleLimits.sanitize(preset.style))
            assertTrue(preset.builtIn)
        }
    }

    // ---------------------------------------------------------------- remembered next episode

    /**
     * Mirrors the player's `LaunchedEffect(surfaceState.stream)`: a new episode re-applies the
     * viewer's chosen label when that label exists on the new source, otherwise the source default —
     * and an explicit "off" stays off.
     */
    private fun pickForNextEpisode(
        subtitles: List<StreamSubtitle>,
        preferredLabel: String?,
        subtitlesOffByViewer: Boolean,
        dubAudio: Boolean,
    ): StreamSubtitle? {
        if (subtitles.isEmpty() || subtitlesOffByViewer) return null
        return preferredLabel?.let { label -> subtitles.firstOrNull { it.label == label } }
            ?: StreamTracks.autoPick(subtitles, dub = dubAudio)
    }

    @Test
    fun `the chosen subtitle track is remembered for the next episode or falls back`() {
        val episode1 = StreamTracks.parse(trackJson).subtitles
        assertEquals("Spanish", episode1.first { it.label == "Spanish" }.label)

        // Viewer ignores the English default and picks Spanish on episode 1.
        val chosenLabel = episode1.first { it.label == "Spanish" }.label
        val nextEpisode = episode1

        // Episode 2 offers the same labels → Spanish stays selected.
        assertEquals(
            "Spanish",
            pickForNextEpisode(nextEpisode, preferredLabel = chosenLabel, subtitlesOffByViewer = false, dubAudio = true)?.label,
        )

        // Episode 3 only ships English tracks → the remembered label is absent, so the source default wins.
        val englishOnly = episode1.filterNot { it.label == "Spanish" || it.language == "spa" }
        assertEquals(
            "English (CR English)",
            pickForNextEpisode(englishOnly, preferredLabel = chosenLabel, subtitlesOffByViewer = false, dubAudio = false)?.label,
        )
        assertEquals(
            "English (Forced)",
            pickForNextEpisode(englishOnly, preferredLabel = chosenLabel, subtitlesOffByViewer = false, dubAudio = true)?.label,
        )

        // Turning subtitles off is remembered for the next episode too.
        assertNull(
            pickForNextEpisode(nextEpisode, preferredLabel = chosenLabel, subtitlesOffByViewer = true, dubAudio = false),
        )

        // With no manual pick, a fresh episode uses the source default.
        assertEquals(
            "English (CR English)",
            pickForNextEpisode(nextEpisode, preferredLabel = null, subtitlesOffByViewer = false, dubAudio = false)?.label,
        )
    }
}
