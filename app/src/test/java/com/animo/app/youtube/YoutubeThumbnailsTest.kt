package com.animo.app.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YoutubeThumbnailsTest {

    @Test
    fun `small video thumbnails upgrade to the 1280x720 file`() {
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg",
            YoutubeThumbnails.highRes("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"),
        )
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg",
            YoutubeThumbnails.highRes("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg?sqp=abc&rs=def"),
        )
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg",
            YoutubeThumbnails.highRes("https://i.ytimg.com/vi_webp/dQw4w9WgXcQ/sddefault.webp"),
        )
    }

    @Test
    fun `urls that are already big or not YouTube video thumbnails stay untouched`() {
        assertNull(YoutubeThumbnails.highRes("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg"))
        assertNull(YoutubeThumbnails.highRes("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg"))
        assertNull(YoutubeThumbnails.highRes("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720b.jpg?sqp=1"))
        assertNull(YoutubeThumbnails.highRes("https://yt3.googleusercontent.com/abc=s176"))
        assertNull(YoutubeThumbnails.highRes("https://example.com/vi/dQw4w9WgXcQ/hqdefault.jpg"))
        assertNull(YoutubeThumbnails.highRes("https://i.ytimg.com/vi/short/hqdefault.jpg"))
        assertNull(YoutubeThumbnails.highRes(null))
        assertNull(YoutubeThumbnails.highRes(""))
    }
}
