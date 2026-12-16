package com.animo.app.userflow

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.ServerOption
import com.animo.app.domain.model.StreamAlternate
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.model.StreamSubtitle
import com.animo.app.download.DownloadEngine
import com.animo.app.download.DownloadEntry
import com.animo.app.download.DownloadStatus
import com.animo.app.download.DownloadStore
import com.animo.app.download.OfflineFirstStreamRepository
import com.animo.app.download.formatSpeed
import com.animo.app.download.formatTimeLeft
import com.animo.app.ui.settings.DownloadQuality
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Journey 4 — downloads.
 *
 * Pick a language and quality, watch the state machine move QUEUED → RUNNING → DONE (including the
 * app being killed mid-download), save a real file through [DownloadEngine], play it offline through
 * [OfflineFirstStreamRepository] even with the network dead, then delete it and reclaim the space.
 */
class DownloadFlowJourneyTest {

    private lateinit var directory: File
    private lateinit var storeFile: File

    private val animeId = 1001
    private val episodeId = 900_001L
    private val episode = Episode(
        id = episodeId,
        animeId = animeId,
        number = 1,
        title = "The Journey's End",
        subUrl = "https://primary.invalid/sub/1",
        dubUrl = "https://primary.invalid/dub/1",
    )

    @Before
    fun setUp() {
        directory = File.createTempFile("animo-download-flow", "").let { file ->
            file.delete()
            file.mkdirs()
            file
        }
        storeFile = File(directory, "downloads.json")
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    // ---------------------------------------------------------------- choose language + quality

    @Test
    fun `choosing a language and quality creates a queued download with the right keys`() = runBlocking {
        val primary = ServerOption(
            server = StreamServer.PRIMARY,
            languages = listOf(
                ServerLanguage(id = "sub", label = "Original (SUB)", audio = AudioTrack.SUB, languageCode = "ja"),
                ServerLanguage(id = "dub", label = "English (DUB)", audio = AudioTrack.DUB, languageCode = "en"),
            ),
            probed = true,
        )
        val alternative = ServerOption(
            server = StreamServer.ALTERNATIVE,
            languages = listOf(
                ServerLanguage(id = "hi", label = "Hindi", audio = AudioTrack.DUB, languageCode = "hi"),
            ),
            probed = true,
        )
        val hindi = alternative.languages.single()
        assertEquals("Hindi", hindi.label)
        assertEquals(AudioTrack.DUB, hindi.audio)
        assertEquals("hi", hindi.languageCode)

        // Quality options come from the stream's own renditions (no network for alternates).
        val stream = testStream(
            container = StreamContainer.PROGRESSIVE,
            alternates = listOf(
                StreamAlternate(label = "480p", height = 480, url = "https://cdn.invalid/480.mp4"),
                StreamAlternate(label = "1080p", height = 1080, url = "https://cdn.invalid/1080.mp4"),
                StreamAlternate(label = "720p", height = 720, url = "https://cdn.invalid/720.mp4"),
            ),
        )
        val engine = DownloadEngine(OkHttpClient())
        val options = engine.options(stream)
        assertEquals(listOf(1080, 720, 480), options.map { it.height })

        // HD (720p) picks 720p, HIGHEST picks the top rung.
        val hd = DownloadEngine.pickByHeight(options, DownloadQuality.HD.targetHeight) { it.height }
        assertEquals(720, hd?.height)
        val highest = DownloadEngine.pickByHeight(options, DownloadQuality.HIGHEST.targetHeight) { it.height }
        assertEquals(1080, highest?.height)
        // A target below every rendition still lands on the lowest available rather than failing.
        assertEquals(480, DownloadEngine.pickByHeight(options, 360) { it.height }?.height)

        val store = DownloadStore(storeFile)
        val key = "lang-${hindi.languageCode}"
        val id = DownloadEntry.idOf(episodeId, key)
        assertEquals("$episodeId:lang-hi", id)
        assertTrue(id != DownloadEntry.idOf(episodeId, AudioTrack.SUB.name))

        val entry = DownloadEntry(
            id = id,
            animeId = animeId,
            animeTitle = "Naruto (Hindi)",
            episodeId = episodeId,
            episodeNumber = episode.number,
            episodeTitle = episode.title,
            audio = hindi.audio.name,
            server = alternative.server.number,
            languageId = hindi.id,
            languageLabel = hindi.label,
            subtitleLabel = "English",
            targetHeight = DownloadQuality.HD.targetHeight,
            createdAtMs = 1_700_000_000_000L,
        )
        store.upsert(entry)

        val reloaded = DownloadStore(storeFile)
        val saved = reloaded.get(id)
        assertNotNull(saved)
        assertEquals(DownloadStatus.QUEUED, saved!!.status)
        assertEquals("DUB", saved.audio)
        assertEquals("hi", saved.languageId)
        assertEquals("Hindi", saved.languageLabel)
        assertEquals(2, saved.server)
        assertEquals("English", saved.subtitleLabel)
        assertEquals(720, saved.targetHeight)
        assertEquals(0f, saved.progress, 0.0001f)
        assertFalse(saved.isFinished)

        // File names stay safe on an SD card.
        val clean = DownloadEngine.sanitize("E01: \"Bad\"/Name? *")
        assertFalse(clean.contains('/'))
        assertFalse(clean.contains(':'))
        assertFalse(clean.contains('?'))
        assertFalse(clean.contains('"'))
        assertTrue(clean.contains("E01"))
    }

    // ---------------------------------------------------------------- state machine

    @Test
    fun `state transitions persist and a crashed RUNNING row re-queues on reload`() = runBlocking {
        val store = DownloadStore(storeFile)
        val id = DownloadEntry.idOf(episodeId, AudioTrack.SUB.name)
        store.upsert(
            DownloadEntry(
                id = id,
                animeId = animeId,
                animeTitle = "Frieren: Beyond Journey's End",
                episodeId = episodeId,
                episodeNumber = 1,
                episodeTitle = "The Journey's End",
                audio = AudioTrack.SUB.name,
                targetHeight = 720,
                status = DownloadStatus.QUEUED,
                createdAtMs = 1_700_000_000_000L,
            ),
        )

        assertEquals(DownloadStatus.QUEUED, store.get(id)!!.status)

        // A job starts: progress, speed and an ETA.
        store.update(id) {
            it.copy(
                status = DownloadStatus.RUNNING,
                bytesDone = 500L,
                bytesTotal = 1_000L,
                progress = 0.5f,
                speedBps = 100L,
                qualityLabel = "720p",
            )
        }
        val running = store.get(id)!!
        assertEquals(DownloadStatus.RUNNING, running.status)
        assertEquals(0.5f, running.progress, 0.0001f)
        assertEquals(5L, running.secondsLeft)
        assertEquals("2 KB/s", formatSpeed(2_048L))
        assertEquals("5 s", formatTimeLeft(5L))
        assertEquals("2 min", formatTimeLeft(125L))
        assertEquals("2 h 05 min", formatTimeLeft(7_500L))

        // Process death mid-download: the next launch must not leave a dead RUNNING spinner.
        val afterKill = DownloadStore(storeFile)
        val recovered = afterKill.get(id)!!
        assertEquals(DownloadStatus.QUEUED, recovered.status)
        assertNull(recovered.secondsLeft)
        assertEquals(500L, recovered.bytesDone)
        assertEquals(1_000L, recovered.bytesTotal)

        // Finish: the file exists, the row is DONE.
        val media = File(directory, "E01 [SUB 720p].mp4").apply { writeBytes(ByteArray(1_000) { it.toByte() }) }
        afterKill.update(id) {
            it.copy(
                status = DownloadStatus.DONE,
                progress = 1f,
                speedBps = 0L,
                filePath = media.absolutePath,
                bytesDone = media.length(),
                bytesTotal = media.length(),
            )
        }
        assertEquals(DownloadStatus.DONE, DownloadStore(storeFile).get(id)!!.status)
        assertTrue(DownloadStore(storeFile).get(id)!!.isFinished)
        assertEquals(1_000L, DownloadStore(storeFile).get(id)!!.bytesDone)

        // A finished download is not re-queued by a reload.
        assertEquals(DownloadStatus.DONE, DownloadStore(storeFile).get(id)!!.status)

        // Removing the media behind the app's back means it is no longer "finished" (Retry, not play).
        media.delete()
        val gone = DownloadStore(storeFile).get(id)!!
        assertEquals(DownloadStatus.DONE, gone.status)
        assertFalse(gone.isFinished)
        assertFalse(gone.file!!.exists())
    }

    // ---------------------------------------------------------------- real engine + loopback

    @Test
    fun `a real progressive download saves the video and its sidecar subtitle`() = runBlocking {
        val body = ByteArray(4_096) { (it % 251).toByte() }
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nHello from the episode\n".toByteArray()
        val seen = mutableListOf<Triple<String, Map<String, String>, String>>()
        val server = MiniHttpServer { path, headers ->
            val userAgent = headers["user-agent"].orEmpty()
            seen += Triple(path, headers, userAgent)
            when (path) {
                "/ep.mp4" -> MiniHttpServer.MiniReply(
                    status = "200 OK",
                    headers = listOf("Content-Type" to "video/mp4"),
                    body = body,
                )
                "/sub.srt" -> MiniHttpServer.MiniReply(
                    status = "200 OK",
                    headers = listOf("Content-Type" to "text/plain"),
                    body = srt,
                )
                else -> MiniHttpServer.MiniReply(status = "404 Not Found", body = "missing".toByteArray())
            }
        }
        try {
            val port = server.port
            val stream = testStream(
                masterUrl = "http://127.0.0.1:$port/ep.mp4",
                referer = "https://primary.invalid/",
                userAgent = "AnimoTest/1.0",
                audio = AudioTrack.SUB,
                container = StreamContainer.PROGRESSIVE,
                subtitles = listOf(
                    StreamSubtitle(
                        url = "http://127.0.0.1:$port/sub.srt",
                        label = "English",
                        language = "en",
                        isDefault = true,
                    ),
                ),
            )
            val progress = mutableListOf<Float>()
            val result = DownloadEngine(OkHttpClient()).download(
                stream = stream,
                targetHeight = DownloadEngine.ORIGINAL.height,
                directory = directory,
                baseName = { quality -> "E01 [SUB $quality]" },
                subtitleLabel = null,
                onProgress = { _, _, fraction -> progress += fraction },
            )

            assertEquals("E01 [SUB Original].mp4", result.file.name)
            assertEquals("Original", result.qualityLabel)
            assertTrue(result.file.exists())
            assertArrayEquals(body, result.file.readBytes())

            val subtitle = result.subtitle
            assertNotNull(subtitle)
            assertTrue(subtitle!!.exists())
            assertEquals("E01 [SUB Original].srt", subtitle.name)
            assertEquals(String(srt), subtitle.readText())

            assertTrue(progress.isNotEmpty())
            assertEquals(1f, progress.last(), 0.0001f)
            assertTrue(seen.any { it.first == "/ep.mp4" && it.third == "AnimoTest/1.0" })
            assertTrue(seen.any { it.first == "/sub.srt" })
        } finally {
            server.close()
        }
    }

    // ---------------------------------------------------------------- offline playback + delete

    @Test
    fun `a downloaded episode plays offline and deleting it falls back to the network`() = runBlocking {
        val store = DownloadStore(storeFile)
        val id = DownloadEntry.idOf(episodeId, AudioTrack.SUB.name)
        val media = File(directory, "E01 [SUB Original].mp4").apply { writeBytes(ByteArray(512)) }
        val subtitle = File(directory, "E01 [SUB Original].srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHi\n") }

        store.upsert(
            DownloadEntry(
                id = id,
                animeId = animeId,
                animeTitle = "Frieren: Beyond Journey's End",
                episodeId = episodeId,
                episodeNumber = 1,
                episodeTitle = "The Journey's End",
                audio = AudioTrack.SUB.name,
                targetHeight = 720,
                status = DownloadStatus.DONE,
                progress = 1f,
                qualityLabel = "720p",
                filePath = media.absolutePath,
                subtitlePath = subtitle.absolutePath,
                bytesDone = media.length(),
                bytesTotal = media.length(),
            ),
        )

        // The app's local lookup: a finished row for this exact episode + audio, mapped to a stream.
        val local: (Long, AudioTrack) -> com.animo.app.domain.model.PlayableStream? = { epId, audio ->
            val entry = store.entries.value
                .firstOrNull { it.id == DownloadEntry.idOf(epId, audio.name) }
                ?.takeIf { it.isFinished }
            entry?.file?.let { file ->
                val sub = entry.subtitlePath?.let(::File)?.takeIf { it.exists() }
                testStream(
                    masterUrl = "file://${file.absolutePath}",
                    referer = "",
                    userAgent = "",
                    audio = audio,
                    container = StreamContainer.PROGRESSIVE,
                    subtitles = listOfNotNull(
                        sub?.let {
                            StreamSubtitle(
                                url = "file://${it.absolutePath}",
                                label = entry.subtitleLabel?.takeIf { label -> label.isNotBlank() } ?: "Subtitles",
                                language = "eng",
                                isDefault = true,
                            )
                        },
                    ),
                )
            }
        }

        val network = RecordingStreamRepository(
            label = "network",
            resolveHandler = { _, _, _, _, _ -> Result.failure(IOException("no connection")) },
        )
        val repository = OfflineFirstStreamRepository(network, local)

        // Offline: the local file wins and the network resolver is never called.
        val offline = repository.resolve(animeId, episode, AudioTrack.SUB).getOrThrow()
        assertTrue(offline.masterUrl.startsWith("file://"))
        assertTrue(offline.masterUrl.endsWith("E01 [SUB Original].mp4"))
        assertEquals(StreamContainer.PROGRESSIVE, offline.container)
        assertEquals(AudioTrack.SUB, offline.audio)
        assertEquals(1, offline.subtitles.size)
        assertTrue(offline.subtitles.single().url.startsWith("file://"))
        assertTrue(network.calls.isEmpty())

        // DUB was not downloaded for this episode, so that request still goes to the network.
        assertTrue(repository.resolve(animeId, episode, AudioTrack.DUB).isFailure)
        assertEquals(1, network.calls.size)
        assertEquals(AudioTrack.DUB, network.calls.single().audio)

        // An explicit server/language is the viewer asking for a different stream: network again.
        assertTrue(repository.resolve(animeId, episode, AudioTrack.SUB, StreamServer.PRIMARY, null).isFailure)
        assertEquals(2, network.calls.size)
        assertEquals(StreamServer.PRIMARY, network.calls.last().server)

        // The viewer deletes the download: files and row go, and playback must use the network.
        media.delete()
        subtitle.delete()
        store.remove(id)

        assertTrue(store.entries.value.isEmpty())
        assertTrue(DownloadStore(storeFile).entries.value.isEmpty())
        assertFalse(media.exists())
        assertFalse(subtitle.exists())
        assertTrue(directory.listFiles().isNullOrEmpty() || directory.listFiles()!!.all { it.name.endsWith(".json") })

        assertTrue(repository.resolve(animeId, episode, AudioTrack.SUB).isFailure)
        assertEquals(3, network.calls.size)
        assertEquals(AudioTrack.SUB, network.calls.last().audio)
    }
}
