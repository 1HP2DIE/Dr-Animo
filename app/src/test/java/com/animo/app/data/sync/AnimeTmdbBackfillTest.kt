package com.animo.app.data.sync

import com.animo.app.data.local.dao.AniIdRow
import com.animo.app.domain.model.TmdbRef
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Queue-driven TMDB id backfill onto anime rows, with fake store and lookup. */
class AnimeTmdbBackfillTest {

    private class FakeStore(private val rows: List<AniIdRow>) {
        val queries = mutableListOf<Int>()
        val saved = mutableMapOf<Int, Pair<Int, String?>>()

        fun backfill(lookup: suspend (String, String?) -> TmdbRef?) =
            AnimeTmdbBackfill(
                rows = { limit ->
                    queries += limit
                    rows.take(limit)
                },
                save = { id, tmdbId, imdbId -> saved[id] = tmdbId to imdbId },
                lookup = lookup,
            )
    }

    private val rows = listOf(
        AniIdRow(id = 1, aniId = "154587", malId = "52991"),
        AniIdRow(id = 2, aniId = "16498", malId = "16498"),
        AniIdRow(id = 3, aniId = "999", malId = null),
    )

    @Test
    fun `rows with a mapping get tmdbId and imdbId written`() = runBlocking {
        val store = FakeStore(rows)
        val asked = mutableListOf<Pair<String, String?>>()
        val backfill = store.backfill { anilistId, malId ->
            asked += anilistId to malId
            when (anilistId) {
                "154587" -> TmdbRef(id = 209867, isSeries = true, imdbId = "tt22248376")
                "16498" -> TmdbRef(id = 1429, isSeries = true, imdbId = "tt2560140")
                else -> null
            }
        }

        val filled = backfill.backfill(limit = 10)

        assertEquals(2, filled)
        assertEquals(209867 to "tt22248376", store.saved[1])
        assertEquals(1429 to "tt2560140", store.saved[2])
        assertTrue(3 !in store.saved)
        assertEquals("154587" to "52991", asked[0])
        assertEquals("16498" to "16498", asked[1])
        assertEquals(listOf(10), store.queries)
    }

    @Test
    fun `mapping miss leaves the row for a later run`() = runBlocking {
        val store = FakeStore(rows)
        val backfill = store.backfill { _, _ -> null }
        assertEquals(0, backfill.backfill())
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun `limit bounds the queue and zero does no work`() = runBlocking {
        val store = FakeStore(rows)
        val backfill = store.backfill { _, _ -> TmdbRef(id = 550, isSeries = false) }
        assertEquals(1, backfill.backfill(limit = 1))
        assertEquals(listOf(1), store.queries)
        assertTrue(store.saved.keys == setOf(1))

        val zeroStore = FakeStore(rows)
        assertEquals(0, zeroStore.backfill { _, _ -> TmdbRef(id = 550, isSeries = false) }.backfill(limit = 0))
        assertTrue(zeroStore.queries.isEmpty())
    }

    @Test
    fun `one failed lookup or blank id does not stop the rest`() = runBlocking {
        val saved = mutableMapOf<Int, Pair<Int, String?>>()
        val logs = mutableListOf<String>()
        val filled = AnimeTmdbBackfill(
            rows = {
                listOf(
                    AniIdRow(id = 1, aniId = "  ", malId = null),
                    AniIdRow(id = 2, aniId = "100", malId = null),
                    AniIdRow(id = 3, aniId = "200", malId = null),
                )
            },
            save = { id, tmdbId, imdbId -> saved[id] = tmdbId to imdbId },
            lookup = { anilistId, _ ->
                if (anilistId == "100") throw IllegalStateException("network") else TmdbRef(id = 77, isSeries = true)
            },
            log = { logs += it },
        ).backfill(limit = 10)

        assertEquals(1, filled)
        assertEquals(setOf(3), saved.keys)
        assertTrue(logs.any { it.contains("1/3") })
    }
}
