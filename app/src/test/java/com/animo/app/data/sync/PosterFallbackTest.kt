package com.animo.app.data.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PosterFallbackTest {

    private val okClient = OkHttpClient.Builder().build()

    private val suggestion = """
        {"d":[
          {"id":"tt0371746","l":"Iron Man","y":2008,"qid":"movie",
           "i":{"height":1500,"width":1000,"imageUrl":"https://m.media-amazon.com/images/M/iron.jpg"}},
          {"id":"tt0311343","l":"Ironman Triathlon Special","y":1997,"qid":"movie"}
        ]}
    """.trimIndent()

    @Test
    fun `resolves the poster for the matching imdb id`() = runBlocking {
        val urls = mutableListOf<String>()
        val fallback = PosterFallback(
            client = okClient,
            dispatcher = Dispatchers.Unconfined,
            fetchText = { urls += it; suggestion },
        )

        val poster = fallback.resolve("tt0371746", "Iron Man", 2008)

        assertEquals("https://m.media-amazon.com/images/M/iron.jpg", poster)
        assertEquals(1, urls.size)
        assert(urls[0].contains("Iron%20Man"))
    }

    @Test
    fun `returns null and caches a miss when imdb has no image`() = runBlocking {
        var calls = 0
        val fallback = PosterFallback(
            client = okClient,
            dispatcher = Dispatchers.Unconfined,
            fetchText = { calls += 1; suggestion },
        )

        assertNull(fallback.resolve("tt0311343", "Ironman Triathlon Special", 1997))
        assertNull(fallback.resolve("tt0311343", "Ironman Triathlon Special", 1997))

        // Second title variant ("… 1997") is the second and last query of the first lookup;
        // the cached miss means the repeat call asks nothing.
        assertEquals(2, calls)
    }

    @Test
    fun `ignores rows without an imdb id`() = runBlocking {
        var calls = 0
        val fallback = PosterFallback(
            client = okClient,
            dispatcher = Dispatchers.Unconfined,
            fetchText = { calls += 1; suggestion },
        )

        assertNull(fallback.resolve("", "Iron Man", 2008))
        assertNull(fallback.resolve("nm0000001", "Some Person", null))
        assertEquals(0, calls)
    }
}
