package com.animo.app.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeLoveListTest {

    private fun video(id: String) = YoutubeVideo(id = id, title = id)

    private fun List<YoutubeLovedItem>.ids() = map { it.video.id }

    private fun love(
        items: List<YoutubeLovedItem>,
        id: String,
        now: Long,
        music: Boolean = false,
    ) = YoutubeLoveList.toggle(items, video(id), music, now)

    @Test
    fun toggleAddsAndThenRemoves() {
        val added = love(emptyList(), "a", now = 1L)
        assertEquals(listOf("a"), added.ids())
        assertTrue(love(added, "a", now = 2L).isEmpty())
    }

    @Test
    fun aBlankIdIsIgnored() {
        assertTrue(love(emptyList(), "", now = 1L).isEmpty())
    }

    @Test
    fun theNewestLoveComesFirst() {
        val items = love(love(love(emptyList(), "a", 1L), "b", 2L), "c", 3L)

        assertEquals(listOf("c", "b", "a"), items.ids())
    }

    @Test
    fun filtersSplitVideosAndSongs() {
        val items = love(love(emptyList(), "clip", 1L), "song", 2L, music = true)

        assertEquals(listOf("song", "clip"), YoutubeLoveList.filter(items, YoutubeLoveFilter.ALL).ids())
        assertEquals(listOf("clip"), YoutubeLoveList.filter(items, YoutubeLoveFilter.VIDEOS).ids())
        assertEquals(listOf("song"), YoutubeLoveList.filter(items, YoutubeLoveFilter.MUSIC).ids())
    }

    @Test
    fun serializationRoundTripsAndToleratesBadData() {
        val items = love(love(emptyList(), "a", 1L), "b", 2L, music = true)

        assertEquals(items, YoutubeLoveList.decode(YoutubeLoveList.encode(items)))
        assertTrue(YoutubeLoveList.decode(null).isEmpty())
        assertTrue(YoutubeLoveList.decode("not json").isEmpty())
    }
}
