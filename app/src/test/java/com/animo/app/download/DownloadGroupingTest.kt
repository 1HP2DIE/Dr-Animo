package com.animo.app.download

import com.animo.app.domain.EpisodeSeasons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadGroupingTest {

    private fun entry(
        id: String = "1001:SUB",
        animeId: Int = 1,
        animeTitle: String = "Frieren",
        episodeId: Long = 1_001L,
        episodeNumber: Int = 1,
        episodeTitle: String = "The Journey's End",
        audio: String = "SUB",
        status: DownloadStatus = DownloadStatus.DONE,
        createdAtMs: Long = 1_000L,
    ) = DownloadEntry(
        id = id,
        animeId = animeId,
        animeTitle = animeTitle,
        episodeId = episodeId,
        episodeNumber = episodeNumber,
        episodeTitle = episodeTitle,
        audio = audio,
        targetHeight = 720,
        status = status,
        createdAtMs = createdAtMs,
    )

    @Test
    fun `season and episode numbers are read from the episode title`() {
        assertEquals(2, DownloadGrouping.seasonFromEpisodeTitle("S2 · Ep 5 · Name"))
        assertEquals(5, DownloadGrouping.episodeNumber("S2 · Ep 5 · Name", 99))

        assertEquals(1, DownloadGrouping.seasonFromEpisodeTitle("S1 · Ep 12"))
        assertEquals(12, DownloadGrouping.episodeNumber("S1 · Ep 12", 99))

        assertEquals(3, DownloadGrouping.seasonFromEpisodeTitle("Season 3 · Ep 4 · X"))
        assertEquals(4, DownloadGrouping.episodeNumber("Season 3 · Ep 4 · X", 99))

        assertEquals(2, DownloadGrouping.seasonFromEpisodeTitle("2nd Season · Ep 1"))
        assertEquals(1, DownloadGrouping.episodeNumber("2nd Season · Ep 1", 99))

        assertEquals(2, DownloadGrouping.seasonFromEpisodeTitle("Season II · Ep 7"))
        assertEquals(7, DownloadGrouping.episodeNumber("Season II · Ep 7", 99))

        assertNull(DownloadGrouping.seasonFromEpisodeTitle("Episode 4"))
        assertEquals(4, DownloadGrouping.episodeNumber("Episode 4", 99))
        assertEquals(7, DownloadGrouping.episodeNumber("Ep 7", 99))
        assertEquals(3, DownloadGrouping.episodeNumber("The Journey's End", 3))
    }

    @Test
    fun `season and series title are read from the anime title`() {
        assertEquals(2, DownloadGrouping.seasonFromTitle("Blue Box Season 2"))
        assertEquals("Blue Box", DownloadGrouping.seriesTitle("Blue Box Season 2"))

        assertEquals(2, DownloadGrouping.seasonFromTitle("Blue Box 2nd Season"))
        assertEquals("Blue Box", DownloadGrouping.seriesTitle("Blue Box 2nd Season"))

        assertEquals(2, DownloadGrouping.seasonFromTitle("Blue Box Season II"))
        assertEquals("Blue Box", DownloadGrouping.seriesTitle("Blue Box Season II"))

        assertNull(DownloadGrouping.seasonFromTitle("Dr. STONE: Science Future"))

        assertNull(DownloadGrouping.seasonFromTitle("Frieren"))
        assertEquals("Frieren", DownloadGrouping.seriesTitle("Frieren"))
    }

    @Test
    fun `blank titles parse to nothing and never throw`() {
        assertNull(DownloadGrouping.seasonFromEpisodeTitle(""))
        assertNull(DownloadGrouping.seasonFromEpisodeTitle("   "))
        assertNull(DownloadGrouping.seasonFromTitle(""))
        assertNull(DownloadGrouping.seasonFromTitle("   "))
        assertEquals("", DownloadGrouping.seriesTitle(""))
        assertEquals("", DownloadGrouping.seriesTitle("   "))
        assertEquals("", DownloadGrouping.episodeName(""))
        assertEquals("", DownloadGrouping.episodeName("   "))
        assertEquals(4, DownloadGrouping.episodeNumber("", 4))
        assertEquals(1, DownloadGrouping.seasonOf("", ""))
    }

    @Test
    fun `seasonOf prefers the episode title season over the anime title season`() {
        assertEquals(5, DownloadGrouping.seasonOf("Blue Box Season 2", "S5 · Ep 3 · Name"))
        assertEquals(2, DownloadGrouping.seasonOf("Blue Box Season 2", "The Journey's End"))
        assertEquals(2, DownloadGrouping.seasonOf("Blue Box Season 2", "Episode 5"))
        assertEquals(3, DownloadGrouping.seasonOf("Frieren", "S3 · Ep 1"))
        assertEquals(1, DownloadGrouping.seasonOf("Frieren", "The Journey's End"))
    }

    @Test
    fun `words starting with s are not read as a season marker`() {
        assertNull(DownloadGrouping.seasonFromEpisodeTitle("Saga of Tanya"))
        assertNull(DownloadGrouping.seasonFromTitle("Saga of Tanya the Evil"))
        assertNull(DownloadGrouping.seasonFromEpisodeTitle("S1ngle"))
        assertNull(DownloadGrouping.seasonFromTitle("S1ngle"))
    }

    @Test
    fun `episode name strips the season and episode prefix and keeps slash names`() {
        assertEquals("Komaro and the Zoo", DownloadGrouping.episodeName("S9 · Ep 9 · Komaro and the Zoo"))
        assertEquals(
            "Komaro and the Zoo / Arisu in No-Bra-Land",
            DownloadGrouping.episodeName("S1 · Ep 9 · Komaro and the Zoo / Arisu in No-Bra-Land"),
        )
        assertEquals("Name", DownloadGrouping.episodeName("S2 · Ep 5 · Name"))
        assertEquals("Episode 4", DownloadGrouping.episodeName("Episode 4"))
        assertEquals("The Journey's End", DownloadGrouping.episodeName("The Journey's End"))
        assertEquals("", DownloadGrouping.episodeName("S2 · Ep 5"))
        assertEquals("", DownloadGrouping.episodeName(""))
    }

    @Test
    fun `tag shows the season from the episode title first and season one otherwise`() {
        assertEquals(
            "S5 · E3",
            DownloadGrouping.tag(
                entry(animeTitle = "Blue Box Season 2", episodeNumber = 3, episodeTitle = "S5 · Ep 3 · Name"),
            ),
        )
        assertEquals(
            "S1 · E1",
            DownloadGrouping.tag(entry(animeTitle = "Frieren", episodeNumber = 1, episodeTitle = "The Journey's End")),
        )
        assertEquals(
            "S2 · E5",
            DownloadGrouping.tag(
                entry(animeTitle = "Blue Box Season 2", episodeNumber = 5, episodeTitle = "S2 · Ep 5 · The Final Match"),
            ),
        )
    }

    @Test
    fun `no entries group to no sections`() {
        assertTrue(DownloadGrouping.group(emptyList()).isEmpty())
    }

    @Test
    fun `two seasons of one series become two sections ordered by newest and by episode inside`() {
        val entries = listOf(
            entry(id = "s1e3", animeTitle = "Blue Box", episodeNumber = 3, episodeTitle = "Episode 3", episodeId = 103, createdAtMs = 1_500L),
            entry(id = "s1e1", animeTitle = "Blue Box", episodeNumber = 1, episodeTitle = "Episode 1", episodeId = 101, createdAtMs = 1_100L),
            entry(id = "s1e2", animeTitle = "Blue Box", episodeNumber = 2, episodeTitle = "Episode 2", episodeId = 102, createdAtMs = 1_300L),
            entry(id = "s2e2", animeTitle = "Blue Box Season 2", episodeNumber = 2, episodeTitle = "S2 · Ep 2", episodeId = 202, createdAtMs = 2_400L),
            entry(id = "s2e1", animeTitle = "Blue Box Season 2", episodeNumber = 1, episodeTitle = "S2 · Ep 1", episodeId = 201, createdAtMs = 2_200L),
        )

        val groups = DownloadGrouping.group(entries)

        assertEquals(listOf("Blue Box" to 2, "Blue Box" to 1), groups.map { it.series to it.season })
        assertEquals(listOf(1, 2), groups[0].entries.map { it.episodeNumber })
        assertEquals(listOf("s2e1", "s2e2"), groups[0].entries.map { it.id })
        assertEquals(listOf(1, 2, 3), groups[1].entries.map { it.episodeNumber })
        assertEquals(listOf("s1e1", "s1e2", "s1e3"), groups[1].entries.map { it.id })
    }

    @Test
    fun `same season from two anime rows merges into one section`() {
        val entries = listOf(
            entry(id = "a", animeId = 1, animeTitle = "Blue Box", episodeNumber = 1, episodeTitle = "Episode 1", episodeId = 11, createdAtMs = 1_000L),
            entry(id = "b", animeId = 2, animeTitle = "Blue Box", episodeNumber = 2, episodeTitle = "Episode 2", episodeId = 12, createdAtMs = 2_000L),
            entry(id = "c", animeId = 2, animeTitle = "Blue Box", episodeNumber = 2, episodeTitle = "Episode 2", episodeId = 13, audio = "DUB", createdAtMs = 2_100L),
        )

        val groups = DownloadGrouping.group(entries)

        assertEquals(1, groups.size)
        assertEquals("Blue Box", groups[0].series)
        assertEquals(1, groups[0].season)
        assertEquals(listOf("a", "b", "c"), groups[0].entries.map { it.id })
    }

    @Test
    fun `different series stay in separate sections ordered by newest`() {
        val entries = listOf(
            entry(id = "f", animeTitle = "Frieren", episodeNumber = 1, episodeTitle = "The Journey's End", createdAtMs = 1_000L),
            entry(id = "o", animeTitle = "One Piece", episodeNumber = 5, episodeTitle = "Romance Dawn", createdAtMs = 5_000L),
        )

        val groups = DownloadGrouping.group(entries)

        assertEquals(listOf("One Piece", "Frieren"), groups.map { it.series })
        assertEquals(listOf(listOf("o"), listOf("f")), groups.map { g -> g.entries.map { it.id } })
    }

    @Test
    fun `ampersand, punctuation and casing differences merge into one series`() {
        val entries = listOf(
            entry(id = "a", animeTitle = "Aria & Co", episodeNumber = 1, episodeTitle = "Episode 1", episodeId = 11, createdAtMs = 1_000L),
            entry(id = "b", animeTitle = "Aria and Co", episodeNumber = 2, episodeTitle = "Episode 2", episodeId = 12, createdAtMs = 2_000L),
            entry(id = "c", animeTitle = "aria and co.", episodeNumber = 3, episodeTitle = "Episode 3", episodeId = 13, createdAtMs = 3_000L),
        )

        val groups = DownloadGrouping.group(entries)

        assertEquals(1, groups.size)
        assertEquals(listOf("a", "b", "c"), groups[0].entries.map { it.id })
        assertEquals("aria and co.", groups[0].series)
    }

    @Test
    fun `heading falls back to episode number when the title is only a prefix`() {
        val blankAfterSeason = DownloadGrouping.heading("Blue Box", "S2 · Ep 5", 23)
        assertEquals("Episode 5", blankAfterSeason.name)
        assertEquals("S2 · E5", blankAfterSeason.tag)

        val withName = DownloadGrouping.heading("Blue Box Season 2", "S5 · Ep 3 · The Final Match", 1)
        assertEquals("The Final Match", withName.name)
        assertEquals("S5 · E3", withName.tag)

        val plainName = DownloadGrouping.heading("Frieren", "The Journey's End", 1)
        assertEquals("The Journey's End", plainName.name)
        assertEquals("S1 · E1", plainName.tag)

        val emptyTitle = DownloadGrouping.heading("Blue Box Season 2", "", 7)
        assertEquals("Episode 7", emptyTitle.name)
        assertEquals("S2 · E7", emptyTitle.tag)
    }

    @Test
    fun `group pins running and failed rows above finished ones`() {
        val entries = listOf(
            entry(id = "done1", episodeNumber = 1, episodeTitle = "Episode 1", episodeId = 101, status = DownloadStatus.DONE, createdAtMs = 1_000L),
            entry(id = "done2", episodeNumber = 2, episodeTitle = "Episode 2", episodeId = 102, status = DownloadStatus.DONE, createdAtMs = 1_100L),
            entry(id = "failed3", episodeNumber = 3, episodeTitle = "Episode 3", episodeId = 103, status = DownloadStatus.FAILED, createdAtMs = 1_200L),
            entry(id = "running4", episodeNumber = 4, episodeTitle = "Episode 4", episodeId = 104, status = DownloadStatus.RUNNING, createdAtMs = 1_300L),
            entry(id = "queued5", episodeNumber = 5, episodeTitle = "Episode 5", episodeId = 105, status = DownloadStatus.QUEUED, createdAtMs = 1_400L),
        )

        val groups = DownloadGrouping.group(entries)

        assertEquals(1, groups.size)
        assertEquals("Frieren", groups[0].series)
        assertEquals(
            listOf("running4", "queued5", "failed3", "done1", "done2"),
            groups[0].entries.map { it.id },
        )
    }

    @Test
    fun `group sections stay ordered by newest row even when the active row is in the older series`() {
        val entries = listOf(
            entry(id = "f1", animeTitle = "Frieren", episodeNumber = 1, episodeTitle = "Episode 1", episodeId = 11, status = DownloadStatus.DONE, createdAtMs = 1_000L),
            entry(id = "o1", animeTitle = "One Piece", episodeNumber = 1, episodeTitle = "Episode 1", episodeId = 21, status = DownloadStatus.DONE, createdAtMs = 500L),
            entry(id = "o2", animeTitle = "One Piece", episodeNumber = 2, episodeTitle = "Episode 2", episodeId = 22, status = DownloadStatus.RUNNING, createdAtMs = 600L),
        )

        val groups = DownloadGrouping.group(entries)

        assertEquals(listOf("Frieren", "One Piece"), groups.map { it.series })
        assertEquals(listOf("f1"), groups[0].entries.map { it.id })
        assertEquals(listOf("o2", "o1"), groups[1].entries.map { it.id })
    }

    @Test
    fun `EpisodeSeasons parses the same season episode number and name as the grouping`() {
        assertEquals(5, EpisodeSeasons.seasonFromEpisodeTitle("S5 · Ep 3 · The Final Match"))
        assertEquals(2, EpisodeSeasons.seasonFromTitle("Blue Box Season 2"))
        assertNull(EpisodeSeasons.seasonFromEpisodeTitle("The Journey's End"))
        assertEquals(3, EpisodeSeasons.episodeNumber("S5 · Ep 3 · The Final Match", 99))
        assertEquals(7, EpisodeSeasons.episodeNumber("", 7))
        assertEquals("The Final Match", EpisodeSeasons.episodeName("S5 · Ep 3 · The Final Match"))
        assertEquals("", EpisodeSeasons.episodeName("S2 · Ep 5"))
    }
}
