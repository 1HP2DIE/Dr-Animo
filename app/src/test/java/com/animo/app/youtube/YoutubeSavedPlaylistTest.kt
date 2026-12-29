package com.animo.app.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeSavedPlaylistTest {

    private fun video(id: String, channelId: String? = null) =
        YoutubeVideo(id = id, title = id, channelId = channelId)

    private fun List<YoutubeVideo>.ids() = map { it.id }

    private fun playlists(vararg names: String): List<YoutubeSavedPlaylist> {
        var items = emptyList<YoutubeSavedPlaylist>()
        names.forEachIndexed { index, name ->
            items = YoutubeSavedPlaylists.create(items, name, index.toLong(), "pl-$index")
        }
        return items
    }

    private fun List<YoutubeSavedPlaylist>.names() = map { it.name }

    private fun List<YoutubeSavedPlaylist>.videosOf(id: String) =
        first { it.id == id }.videos.ids()

    @Test
    fun createPrependNewestFirstAndTrimsTheName() {
        val created = playlists("One", "Two")
        val single = YoutubeSavedPlaylists.create(emptyList(), "  One  ", 7L, "pl").single()

        assertEquals(listOf("Two", "One"), created.names())
        assertEquals(listOf("pl-1", "pl-0"), created.map { it.id })
        assertEquals("One", single.name)
        assertEquals(7L, single.createdAt)
        assertTrue(single.videos.isEmpty())
    }

    @Test
    fun createRejectsABlankNameAndAUsedId() {
        val existing = playlists("One")

        assertEquals(existing, YoutubeSavedPlaylists.create(existing, "   ", 9L, "pl-9"))
        assertEquals(existing, YoutubeSavedPlaylists.create(existing, "", 9L, "pl-9"))
        assertEquals(existing, YoutubeSavedPlaylists.create(existing, "Two", 9L, " "))
        assertEquals(existing, YoutubeSavedPlaylists.create(existing, "Two", 9L, "pl-0"))
    }

    @Test
    fun playlistsAreCappedDroppingTheOldest() {
        var items = emptyList<YoutubeSavedPlaylist>()
        repeat(YoutubeSavedPlaylists.PlaylistLimit + 5) { index ->
            items = YoutubeSavedPlaylists.create(items, "p$index", index.toLong(), "id$index")
        }

        assertEquals(YoutubeSavedPlaylists.PlaylistLimit, items.size)
        assertEquals("id${YoutubeSavedPlaylists.PlaylistLimit + 4}", items.first().id)
        assertEquals("id5", items.last().id)
    }

    @Test
    fun addVideoPrependsAndNeverDuplicates() {
        val base = playlists("One")
        val once = YoutubeSavedPlaylists.addVideo(base, "pl-0", video("a"))
        val twice = YoutubeSavedPlaylists.addVideo(once, "pl-0", video("b"))

        assertEquals(listOf("b", "a"), twice.videosOf("pl-0"))
        assertEquals(twice, YoutubeSavedPlaylists.addVideo(twice, "pl-0", video("a")))
        assertEquals(twice, YoutubeSavedPlaylists.addVideo(twice, "pl-0", video("a", "chan")))
    }

    @Test
    fun addVideoIgnoresABlankIdAndAnUnknownPlaylist() {
        val base = YoutubeSavedPlaylists.addVideo(playlists("One"), "pl-0", video("a"))

        assertEquals(base, YoutubeSavedPlaylists.addVideo(base, "pl-0", video(" ")))
        assertEquals(base, YoutubeSavedPlaylists.addVideo(base, "nope", video("b")))
    }

    @Test
    fun aPlaylistVideosAreCapped() {
        var items = playlists("One")
        repeat(YoutubeSavedPlaylists.PlaylistVideoLimit + 5) { index ->
            items = YoutubeSavedPlaylists.addVideo(items, "pl-0", video("v$index"))
        }

        val ids = items.videosOf("pl-0")
        assertEquals(YoutubeSavedPlaylists.PlaylistVideoLimit, ids.size)
        assertEquals("v${YoutubeSavedPlaylists.PlaylistVideoLimit + 4}", ids.first())
        assertEquals("v5", ids.last())
    }

    @Test
    fun toggleVideoAddsThenRemoves() {
        val base = playlists("One")
        val added = YoutubeSavedPlaylists.toggleVideo(base, "pl-0", video("a"))

        assertEquals(listOf("a"), added.videosOf("pl-0"))
        assertTrue(YoutubeSavedPlaylists.toggleVideo(added, "pl-0", video("a"))
            .videosOf("pl-0").isEmpty())
        assertEquals(base, YoutubeSavedPlaylists.toggleVideo(base, "pl-0", video("")))
        assertEquals(base, YoutubeSavedPlaylists.toggleVideo(base, "nope", video("a")))
    }

    @Test
    fun removeVideosDropsTheGivenIdsAndKeepsOrder() {
        var items = playlists("One", "Two")
        items = YoutubeSavedPlaylists.addVideo(items, "pl-0", video("a"))
        items = YoutubeSavedPlaylists.addVideo(items, "pl-0", video("b"))
        items = YoutubeSavedPlaylists.addVideo(items, "pl-0", video("c"))
        items = YoutubeSavedPlaylists.addVideo(items, "pl-1", video("a"))

        val next = YoutubeSavedPlaylists.removeVideos(items, "pl-0", setOf("b"))

        assertEquals(listOf("c", "a"), next.videosOf("pl-0"))
        assertEquals(listOf("a"), next.videosOf("pl-1"))
        assertEquals(items, YoutubeSavedPlaylists.removeVideos(items, "pl-0", emptySet()))
        assertEquals(items, YoutubeSavedPlaylists.removeVideos(items, "nope", setOf("a")))
    }

    @Test
    fun deleteAndRenameOnlyTouchTheGivenPlaylist() {
        val items = playlists("One", "Two")

        assertEquals(listOf("pl-1"), YoutubeSavedPlaylists.delete(items, "pl-0").map { it.id })
        assertEquals(items, YoutubeSavedPlaylists.delete(items, "nope"))
        assertEquals(
            listOf("Renamed", "One"),
            YoutubeSavedPlaylists.rename(items, "pl-1", "  Renamed ").names(),
        )
        assertEquals(items, YoutubeSavedPlaylists.rename(items, "pl-1", "   "))
        assertEquals(items, YoutubeSavedPlaylists.rename(items, "nope", "Renamed"))
    }

    @Test
    fun removeVideoFromAllDropsItEverywhere() {
        var items = playlists("One", "Two")
        items = YoutubeSavedPlaylists.addVideo(items, "pl-0", video("a"))
        items = YoutubeSavedPlaylists.addVideo(items, "pl-0", video("b"))
        items = YoutubeSavedPlaylists.addVideo(items, "pl-1", video("a"))

        val next = YoutubeSavedPlaylists.removeVideoFromAll(items, "a")

        assertEquals(listOf("b"), next.videosOf("pl-0"))
        assertTrue(next.videosOf("pl-1").isEmpty())
        assertEquals(items, YoutubeSavedPlaylists.removeVideoFromAll(items, " "))
        assertEquals(items, YoutubeSavedPlaylists.removeVideoFromAll(items, "zzz"))
    }

    @Test
    fun totalVideosCountsEverySavedRow() {
        var items = playlists("One", "Two")
        assertEquals(0, YoutubeSavedPlaylists.totalVideos(items))
        items = YoutubeSavedPlaylists.addVideo(items, "pl-0", video("a"))
        items = YoutubeSavedPlaylists.addVideo(items, "pl-1", video("a"))
        assertEquals(2, YoutubeSavedPlaylists.totalVideos(items))
    }

    @Test
    fun containsReportsWhetherAVideoIsSaved() {
        val items = YoutubeSavedPlaylists.addVideo(playlists("One"), "pl-0", video("a"))
        assertTrue(items.first().contains("a"))
        assertFalse(items.first().contains("b"))
    }

    @Test
    fun serializationRoundTrips() {
        var items = playlists("One", "Two")
        items = YoutubeSavedPlaylists.addVideo(items, "pl-0", video("a", "chan"))
        items = YoutubeSavedPlaylists.addVideo(items, "pl-0", video("b"))
        items = YoutubeSavedPlaylists.addVideo(items, "pl-1", video("c"))

        assertEquals(items, YoutubeSavedPlaylists.decode(YoutubeSavedPlaylists.encode(items)))
    }

    @Test
    fun corruptOrBlankInputDecodesToEmpty() {
        assertTrue(YoutubeSavedPlaylists.decode(null).isEmpty())
        assertTrue(YoutubeSavedPlaylists.decode("  ").isEmpty())
        assertTrue(YoutubeSavedPlaylists.decode("not json").isEmpty())
        assertTrue(YoutubeSavedPlaylists.decode("{\"id\":\"pl\"}").isEmpty())
        assertTrue(YoutubeSavedPlaylists.decode("42").isEmpty())
    }

    @Test
    fun oneBadPlaylistDoesNotCostTheWholeList() {
        val raw = """[
            {"id":"pl-a","name":"A","createdAt":5,"videos":[{"id":"v1","title":"one"}]},
            {"id":7,"name":"bad"},
            {"name":"no id"},
            {"id":"","name":"blank"},
            {"id":"pl-b","name":"B","futureField":true,"videos":[]},
            {"id":"pl-a","name":"dup"}
        ]"""

        val items = YoutubeSavedPlaylists.decode(raw)

        assertEquals(listOf("pl-a", "pl-b"), items.map { it.id })
        assertEquals(listOf("A", "B"), items.names())
        assertEquals(listOf("v1"), items.first().videos.ids())
        assertEquals(5L, items.first().createdAt)
    }

    @Test
    fun decodeDropsBadAndDuplicateVideosAndIsCapped() {
        val raw = """[
            {"id":"pl-a","name":"A","videos":[
                {"id":"v1","title":"one"},
                {"id":7},
                {"id":"","title":"blank"},
                {"id":"v1","title":"dup"},
                {"id":"v2","title":"two","futureField":true}
            ]},
            {"id":"pl-b","name":"  B  ","videos":[]}
        ]"""

        val items = YoutubeSavedPlaylists.decode(raw)

        assertEquals(listOf("v1", "v2"), items.first().videos.ids())
        assertEquals("one", items.first().videos.first().title)
        assertEquals("B", items.first { it.id == "pl-b" }.name)

        val videos = (0 until YoutubeSavedPlaylists.PlaylistVideoLimit + 10)
            .joinToString(",", "[", "]") { index -> """{"id":"v$index","title":"t"}""" }
        val capped = YoutubeSavedPlaylists.decode("""[{"id":"pl","name":"P","videos":$videos}]""")

        assertEquals(YoutubeSavedPlaylists.PlaylistVideoLimit, capped.single().videos.size)
        assertEquals("v0", capped.single().videos.first().id)
        assertEquals("v${YoutubeSavedPlaylists.PlaylistVideoLimit - 1}", capped.single().videos.last().id)
    }

    @Test
    fun thePlaylistDecodeIsCappedToo() {
        val raw = (0 until YoutubeSavedPlaylists.PlaylistLimit + 10).joinToString(",", "[", "]") { index ->
            """{"id":"pl-$index","name":"P$index"}"""
        }

        val items = YoutubeSavedPlaylists.decode(raw)

        assertEquals(YoutubeSavedPlaylists.PlaylistLimit, items.size)
        assertEquals("pl-0", items.first().id)
    }
}
