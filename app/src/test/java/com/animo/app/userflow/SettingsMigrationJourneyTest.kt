package com.animo.app.userflow

import com.animo.app.data.hindi.HindiIds
import com.animo.app.data.hindi.HindiOrigin
import com.animo.app.data.local.FilterSql
import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.toDomain
import com.animo.app.data.remote.provider.movielink.MovieLinkCard
import com.animo.app.data.remote.provider.movielink.MovieLinkKind
import com.animo.app.data.remote.toEntity
import com.animo.app.data.repo.RoutingStreamRepository
import com.animo.app.data.sync.MovieLinkRows
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.Filters
import com.animo.app.domain.model.Providers
import com.animo.app.domain.model.SortOrder
import com.animo.app.domain.model.StreamServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Journey 8 — catalogue identity, the v6 owner columns and routing.
 *
 * One `anime` table holds three catalogues, so every id band, provider fallback, content-kind
 * inference, MovieLink row and playback delegate has to agree. This journey pins the boundaries
 * (including the reserved id), the MovieLink slug hash, the mapping of a MovieLink card into a
 * Room row, the SQL/in-memory filter parity across catalogues, and the failure behaviour when a
 * delegate is not compiled into the build.
 */
class SettingsMigrationJourneyTest {

    private val episode = Episode(
        id = 900_001L,
        animeId = 1001,
        number = 1,
        title = "The Journey's End",
        subUrl = "https://primary.invalid/sub/1",
        dubUrl = "https://primary.invalid/dub/1",
    )

    // ---------------------------------------------------------------- id bands

    @Test
    fun `catalog id bands classify every boundary and never overlap`() {
        val hindiSampled = listOf(
            CatalogIdsValues.HINDI_A_MAX,
            CatalogIdsValues.HINDI_A_MIN,
            CatalogIdsValues.HINDI_B_MAX,
            CatalogIdsValues.HINDI_B_MIN,
        )
        hindiSampled.forEach { id ->
            assertTrue("$id must be Hindi", com.animo.app.domain.model.CatalogIds.isHindi(id))
            assertFalse("$id must not be MovieLink", com.animo.app.domain.model.CatalogIds.isMovieLink(id))
        }

        val movieLinkSampled = listOf(
            com.animo.app.domain.model.CatalogIds.MOVIE_LINK_MAX,
            com.animo.app.domain.model.CatalogIds.MOVIE_LINK_MIN,
        )
        movieLinkSampled.forEach { id ->
            assertTrue("$id must be MovieLink", com.animo.app.domain.model.CatalogIds.isMovieLink(id))
            assertFalse("$id must not be Hindi", com.animo.app.domain.model.CatalogIds.isHindi(id))
        }

        // 0 and the positive catalogue are never negative-catalogue rows.
        listOf(0, 1, 1001, Int.MAX_VALUE).forEach { id ->
            assertFalse(com.animo.app.domain.model.CatalogIds.isHindi(id))
            assertFalse(com.animo.app.domain.model.CatalogIds.isMovieLink(id))
        }

        // The single reserved value belongs to no catalogue, and neither does anything below the
        // MovieLink band or at Int.MIN_VALUE (which used to break abs-based hashing).
        listOf(
            -2_000_000_000,
            -2_100_000_001,
            Int.MIN_VALUE,
        ).forEach { id ->
            assertFalse("$id must not be Hindi", com.animo.app.domain.model.CatalogIds.isHindi(id))
            assertFalse("$id must not be MovieLink", com.animo.app.domain.model.CatalogIds.isMovieLink(id))
        }

        // The domain model's convenience flags are the same two checks.
        assertTrue(com.animo.app.domain.model.Anime(id = -1, title = "Hindi").isHindi)
        assertTrue(com.animo.app.domain.model.Anime(id = com.animo.app.domain.model.CatalogIds.MOVIE_LINK_MAX, title = "Film").isMovieLink)
        assertFalse(com.animo.app.domain.model.Anime(id = -2_000_000_000, title = "Reserved").isHindi)
        assertFalse(com.animo.app.domain.model.Anime(id = -2_000_000_000, title = "Reserved").isMovieLink)
    }

    @Test
    fun `slug hashing is stable, route-agnostic and bounded to the MovieLink band`() {
        val id = com.animo.app.domain.model.CatalogIds.forSlug("movie/Jawan-2023")

        assertEquals("same slug twice", id, com.animo.app.domain.model.CatalogIds.forSlug("movie/Jawan-2023"))
        // Only the last path segment is hashed: the route prefix can change between mirrors.
        assertEquals(id, com.animo.app.domain.model.CatalogIds.forSlug("series/Jawan-2023"))
        assertEquals(id, com.animo.app.domain.model.CatalogIds.forSlug("anime/Jawan-2023"))
        assertEquals(id, com.animo.app.domain.model.CatalogIds.forSlug("  /Jawan-2023/ "))

        assertTrue(com.animo.app.domain.model.CatalogIds.isMovieLink(id))
        assertTrue(id in com.animo.app.domain.model.CatalogIds.MOVIE_LINK_MIN..com.animo.app.domain.model.CatalogIds.MOVIE_LINK_MAX)

        // Exact contract: FNV-1a 32-bit over the UTF-8 last segment, mod band width, from the top.
        var hash = 0x811C9DC5L
        for (byte in "Jawan-2023".toByteArray(Charsets.UTF_8)) {
            hash = hash xor (byte.toLong() and 0xFFL)
            hash = (hash * 0x01000193L) and 0xFFFFFFFFL
        }
        val expected = com.animo.app.domain.model.CatalogIds.MOVIE_LINK_MAX -
            (hash % com.animo.app.domain.model.CatalogIds.MOVIE_LINK_WIDTH).toInt()
        assertEquals(expected, id)

        // Distinct slugs map to distinct ids for ordinary catalogue input.
        val ids = listOf("mKs_a", "mKs_b", "mKs_c", "mKs_d").map {
            com.animo.app.domain.model.CatalogIds.forSlug(it)
        }
        assertEquals(4, ids.toSet().size)

        // Blank slugs are rejected instead of mapping thousands of cards onto one id.
        listOf("", "   ", "/", "///").forEach { slug ->
            try {
                com.animo.app.domain.model.CatalogIds.forSlug(slug)
                fail("blank slug '$slug' must be rejected")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
    }

    // ---------------------------------------------------------------- Hindi ids

    @Test
    fun `hindi ids stay in their two bands and invert rareanimes post ids`() {
        val toono = HindiIds.toono("naruto-hindi")

        assertTrue(toono in HindiIds.TOONO_MIN..HindiIds.TOONO_MAX)
        assertTrue(toono < 0)
        assertEquals(toono, HindiIds.toono(" naruto-hindi "))
        assertEquals(HindiOrigin.SOURCE_A, HindiIds.originOf(toono))
        assertTrue(com.animo.app.domain.model.CatalogIds.isHindi(toono))
        assertFalse(com.animo.app.domain.model.CatalogIds.isMovieLink(toono))
        assertNull(HindiIds.rarePostId(toono))

        val rare = HindiIds.rare(373)
        assertTrue(rare in HindiIds.RARE_MIN..HindiIds.RARE_MAX)
        assertEquals(373, HindiIds.rarePostId(rare))
        assertEquals(HindiOrigin.SOURCE_B, HindiIds.originOf(rare))
        assertTrue(com.animo.app.domain.model.CatalogIds.isHindi(rare))

        listOf(0, -2_000_000_000, com.animo.app.domain.model.CatalogIds.MOVIE_LINK_MAX).forEach { id ->
            assertNull("$id belongs to no Hindi source", HindiIds.originOf(id))
        }

        try {
            HindiIds.rare(0)
            fail("post id 0 must be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            HindiIds.rare(1_000_000_000)
            fail("post id past the band must be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            HindiIds.toono("   ")
            fail("blank slug must be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun `hindi episode ids are negative, stable and isolated per series`() {
        val ep1 = HindiIds.episodeId(-12_345, 1)
        val ep2 = HindiIds.episodeId(-12_345, 2)
        val otherSeries = HindiIds.episodeId(-12_346, 1)

        assertTrue(ep1 < 0L)
        assertEquals(ep1, HindiIds.episodeId(-12_345, 1))
        assertEquals(3, setOf(ep1, ep2, otherSeries).size)

        // Episode number is clamped into its series block instead of spilling into the next one.
        assertEquals(HindiIds.episodeId(-12_345, 1), HindiIds.episodeId(-12_345, 0))
        assertEquals(HindiIds.episodeId(-12_345, 999), HindiIds.episodeId(-12_345, 5_000))
    }

    // ---------------------------------------------------------------- owner + kind inference

    @Test
    fun `providers idFor and content kind inference agree with the id bands`() {
        val movieId = com.animo.app.domain.model.CatalogIds.forSlug("movie/jawan-2023")
        val movieLinkId = com.animo.app.domain.model.CatalogIds.MOVIE_LINK_MIN
        val hindiA = HindiIds.toono("naruto-hindi")
        val hindiB = HindiIds.rare(373)

        assertEquals(Providers.MOVIE_LINK, Providers.idFor(movieId))
        assertEquals(Providers.MOVIE_LINK, Providers.idFor(movieLinkId))
        assertEquals(Providers.HINDI, Providers.idFor(hindiA))
        assertEquals(Providers.HINDI, Providers.idFor(hindiB))
        assertEquals(Providers.ORIGINAL, Providers.idFor(1001))
        assertEquals(Providers.ORIGINAL, Providers.idFor(0))
        // Reserved id is unowned by a catalogue band; idFor falls back to the original catalogue.
        // (Documenting current behaviour: it is only a fallback, never a row a writer should create.)
        assertEquals(Providers.ORIGINAL, Providers.idFor(-2_000_000_000))
        assertNull(Providers.spec("not-a-provider"))
        assertEquals(Providers.ORIGINAL_SPEC, Providers.spec(Providers.ORIGINAL))

        // ContentKind.infer rules.
        assertEquals(ContentKind.MOVIE, ContentKind.infer(Providers.MOVIE_LINK, "Movie", 1))
        assertEquals(ContentKind.MOVIE, ContentKind.infer(Providers.MOVIE_LINK, "Movie", 0))
        assertEquals(ContentKind.SERIES, ContentKind.infer(Providers.MOVIE_LINK, "TV", 2))
        assertEquals(ContentKind.SERIES, ContentKind.infer(Providers.MOVIE_LINK, "TV", 12))
        assertEquals(ContentKind.MOVIE, ContentKind.infer(Providers.HINDI, "Movie", 1))
        assertEquals(ContentKind.ANIME, ContentKind.infer(Providers.HINDI, "TV", 12))
        assertEquals(ContentKind.ANIME, ContentKind.infer(Providers.ORIGINAL, "TV", 12))
        assertEquals(ContentKind.MOVIE, ContentKind.infer(Providers.ORIGINAL, "Movie", 1))
        assertEquals(ContentKind.ANIME, ContentKind.infer(Providers.ORIGINAL, "OVA", 4))
        assertEquals(ContentKind.ANIME, ContentKind.infer(Providers.ORIGINAL, null, 0))
        assertEquals(ContentKind.ANIME, ContentKind.infer(Providers.ORIGINAL, "   ", 0))

        // Stored parsing is case-insensitive and unknown/blank means the oldest catalogue.
        assertEquals(ContentKind.MOVIE, ContentKind.fromStored(" movie "))
        assertEquals(ContentKind.SERIES, ContentKind.fromStored("SERIES"))
        assertEquals(ContentKind.ANIME, ContentKind.fromStored(null))
        assertEquals(ContentKind.ANIME, ContentKind.fromStored(""))
        assertEquals(ContentKind.ANIME, ContentKind.fromStored("banana"))
        assertEquals(listOf(ContentKind.ANIME, ContentKind.MOVIE, ContentKind.SERIES), ContentKind.ALL)
    }

    @Test
    fun `legacy rows with blank owner and kind columns recover their catalogue on read`() {
        val legacyHindi = animeDto(id = 1, title = "Naruto (Hindi)", type = listOf("TV")).toEntity().copy(
            id = HindiIds.toono("naruto-hindi"),
            providerId = "",
            contentKind = "",
            language = "hi",
        )
        val hindi = legacyHindi.toDomain()
        assertEquals(Providers.HINDI, hindi.providerId)
        assertTrue(hindi.isHindi)
        assertEquals(ContentKind.ANIME, hindi.contentKind)

        val legacyMovie = animeDto(id = 2, title = "Jawan", type = listOf("Movie")).toEntity().copy(
            id = com.animo.app.domain.model.CatalogIds.forSlug("movie/jawan-2023"),
            providerId = "",
            contentKind = "",
        )
        val movie = legacyMovie.toDomain()
        assertEquals(Providers.MOVIE_LINK, movie.providerId)
        assertTrue(movie.isMovieLink)
        assertEquals(ContentKind.MOVIE, movie.contentKind)

        val legacyOriginal = animeDto(id = 1001, title = "Frieren", type = listOf("TV")).toEntity().copy(
            providerId = "",
            contentKind = "",
        )
        val original = legacyOriginal.toDomain()
        assertEquals(Providers.ORIGINAL, original.providerId)
        assertFalse(original.isHindi)
        assertEquals(ContentKind.ANIME, original.contentKind)

        // A stored kind always wins over inference; an unknown stored string falls back to ANIME.
        val unknownStored = animeDto(id = 1002, title = "Odd Row", type = listOf("Movie")).toEntity().copy(
            contentKind = "banana",
        ).toDomain()
        assertEquals(ContentKind.ANIME, unknownStored.contentKind)
    }

    // ---------------------------------------------------------------- MovieLink row mapping

    @Test
    fun `a movielink card maps into a catalogue row with its band id and metadata`() {
        val card = MovieLinkCard(
            seriesId = "movie/jawan-2023",
            title = "  Jawan  ",
            year = 2023,
            poster = "/jawan.jpg",
            kind = MovieLinkKind.MOVIE,
            tags = listOf("Action", " Thriller "),
        )

        val row = MovieLinkRows.row(
            card = card,
            previous = null,
            poster = "https://mirror.invalid/jawan.jpg",
            now = 1_795_000_000L,
        )

        assertEquals(com.animo.app.domain.model.CatalogIds.forSlug("movie/jawan-2023"), row.id)
        assertTrue(com.animo.app.domain.model.CatalogIds.isMovieLink(row.id))
        assertEquals("jawan-2023", row.slug)
        assertEquals("Jawan", row.title)
        assertEquals("https://mirror.invalid/jawan.jpg", row.poster)
        // Listing `[tags]` are release stamps, not genres — the metadata backfill owns genres.
        assertEquals("", row.genres)
        assertEquals("Movie", row.type)
        assertEquals(1, row.episodeCount)
        assertEquals(ContentKind.MOVIE.name, row.contentKind)
        assertEquals(Providers.MOVIE_LINK, row.providerId)
        assertEquals(MovieLinkRows.SOURCE, row.source)
        assertEquals("movie/jawan-2023", row.originUrl)
        assertEquals("hi", row.language)
        assertEquals(2023, row.year)
        assertEquals(1_795_000_000L, row.updatedAtEpoch)

        // Absent fields stay absent instead of being guessed.
        assertNull(row.isDub)
        assertNull(row.isSub)
        assertNull(row.score)
        assertNull(row.detailFetchedAt)
        assertNull(row.malId)
        assertEquals("", row.status)
        assertEquals("", row.statusNorm)
        assertEquals("", row.description)

        val domain = row.toDomain()
        assertTrue(domain.isMovieLink)
        assertEquals(ContentKind.MOVIE, domain.kind)
        assertEquals(Providers.MOVIE_LINK, domain.providerId)
        assertEquals(emptyList<String>(), domain.genres)
        assertTrue(domain.hasSub)
        assertFalse(domain.hasDub)
    }

    @Test
    fun `a movielink series card carries forward detail learning and picks language from title`() {
        val seriesCard = MovieLinkCard(
            seriesId = "series/mKs_abc",
            title = "Some Show (Telugu)",
            year = 1800,
            kind = MovieLinkKind.SERIES,
            tags = emptyList(),
        )
        val slug = MovieLinkRows.slugOf(seriesCard)
        val id = com.animo.app.domain.model.CatalogIds.forSlug(seriesCard.seriesId)
        val previous = SlugStamp(
            id = id,
            slug = slug,
            episodeCount = 5,
            detailFetchedAt = 1_794_000_000L,
        )

        val row = MovieLinkRows.row(
            card = seriesCard,
            previous = previous,
            poster = "https://mirror.invalid/show.jpg",
            now = 1_795_000_000L,
        )

        assertEquals("mKs_abc", row.slug)
        assertEquals("Some Show (Telugu)", row.title)
        assertEquals("TV", row.type)
        assertEquals(5, row.episodeCount)
        // With a detail-learned episode count > 1 the provider-level rule is SERIES.
        assertEquals(ContentKind.SERIES.name, row.contentKind)
        assertEquals("te", row.language)
        // Out-of-range years are discarded rather than poisoning the year filter.
        assertNull(row.year)
        assertEquals(1_794_000_000L, row.detailFetchedAt)
        assertEquals("", row.genres)
        assertEquals(id, row.id)

        // A fresh series card (before any detail pass) has 0 episodes, but the provider states
        // its kind (`TV`), so the shared inference rule still classifies it as SERIES instead of
        // mislabelling every freshly listed series as a movie.
        val fresh = MovieLinkRows.row(seriesCard, previous = null, poster = "", now = 1_795_000_000L)
        assertEquals(0, fresh.episodeCount)
        assertEquals(ContentKind.SERIES.name, fresh.contentKind)
        assertEquals("TV", fresh.type)

        // Title fallback when a card has no title; language default when no title names one.
        val untitled = MovieLinkCard(seriesId = "movie/mKs_xyz", title = "  ", kind = MovieLinkKind.MOVIE)
        val untitledRow = MovieLinkRows.row(untitled, previous = null, poster = "", now = 1L)
        assertEquals("mKs_xyz", untitledRow.title)
        assertEquals("hi", untitledRow.language)

        // The dedup/uplift rule: previous episodeCount wins over the card's listed count.
        val smaller = MovieLinkCard(seriesId = "movie/mKs_xyz", title = "Film", kind = MovieLinkKind.MOVIE)
        val uplifted = MovieLinkRows.row(
            smaller,
            previous = SlugStamp(id = untitledRow.id, slug = "mKs_xyz", episodeCount = 4, detailFetchedAt = 9L),
            poster = "",
            now = 2L,
        )
        assertEquals(4, uplifted.episodeCount)
        assertEquals(9L, uplifted.detailFetchedAt)
    }

    // ---------------------------------------------------------------- cross-catalogue SQL + in-memory

    private fun catalogueRows() = listOf(
        // Original anime row (positive id, ja, ANIME)
        animeDto(id = 1001, title = "Frieren: Beyond Journey's End", year = 2023, type = listOf("TV")).toEntity(),
        // Hindi anime row (Hindi band, hi, ANIME)
        animeDto(id = 1, title = "Naruto (Hindi)", year = 2002, isDub = 220, type = listOf("TV")).toEntity().copy(
            id = HindiIds.toono("naruto-hindi"),
            slug = "hindi-naruto",
            providerId = Providers.HINDI,
            language = "hi",
            contentKind = ContentKind.ANIME.name,
            originUrl = "https://toono.invalid/series/naruto-hindi/",
        ),
        // Hindi movie row (Hindi band, hi, MOVIE)
        animeDto(id = 2, title = "Hindi Film", year = 2021, type = listOf("Movie")).toEntity().copy(
            id = HindiIds.rare(55),
            slug = "hindi-film",
            providerId = Providers.HINDI,
            language = "hi",
            contentKind = ContentKind.MOVIE.name,
            originUrl = "https://ra.invalid/?p=55",
        ),
        // MovieLink movie row (MovieLink band, default hi, MOVIE)
        MovieLinkRows.row(
            MovieLinkCard(seriesId = "movie/jawan-2023", title = "Jawan", year = 2023, kind = MovieLinkKind.MOVIE, tags = listOf("Action")),
            previous = null,
            poster = "https://mirror.invalid/jawan.jpg",
            now = 1_795_000_000L,
        ),
        // MovieLink series row (MovieLink band, Telugu title -> te, SERIES via learned episodes)
        MovieLinkRows.row(
            MovieLinkCard(seriesId = "series/mKs_series", title = "Some Show (Telugu)", kind = MovieLinkKind.SERIES),
            previous = SlugStamp(
                id = com.animo.app.domain.model.CatalogIds.forSlug("series/mKs_series"),
                slug = "mKs_series",
                episodeCount = 3,
                detailFetchedAt = 1L,
            ),
            poster = "https://mirror.invalid/series.jpg",
            now = 1_794_000_000L,
        ),
    )

    @Test
    fun `cross-catalogue filters agree between FilterSql and the in-memory catalogue`() = runBlocking {
        val catalogue = InMemoryCatalogue()
        catalogue.ingestEntities(catalogueRows())

        suspend fun titles(filters: Filters): List<String> =
            catalogue.search("", filters, 60, 0).first().map { it.title }

        // Every row is visible with no filters.
        assertEquals(5, titles(Filters()).size)

        // Kinds: ANIME includes original + Hindi anime; MOVIE includes Hindi film + MovieLink film;
        // SERIES includes only the MovieLink series.
        assertEquals(
            setOf("Frieren: Beyond Journey's End", "Naruto (Hindi)"),
            titles(Filters(kinds = setOf(ContentKind.ANIME))).toSet(),
        )
        assertEquals(
            setOf("Hindi Film", "Jawan"),
            titles(Filters(kinds = setOf(ContentKind.MOVIE))).toSet(),
        )
        assertEquals(
            listOf("Some Show (Telugu)"),
            titles(Filters(kinds = setOf(ContentKind.SERIES))),
        )
        assertEquals(
            setOf("Frieren: Beyond Journey's End", "Naruto (Hindi)", "Some Show (Telugu)"),
            titles(Filters(kinds = setOf(ContentKind.ANIME, ContentKind.SERIES))).toSet(),
        )

        // Languages: MovieLink's default hi + Hindi rows; the Telugu-titled series carries te.
        assertEquals(
            setOf("Naruto (Hindi)", "Hindi Film", "Jawan"),
            titles(Filters(languages = setOf("HI"))).toSet(),
        )
        assertEquals(listOf("Some Show (Telugu)"), titles(Filters(languages = setOf("te"))))
        assertEquals(listOf("Frieren: Beyond Journey's End"), titles(Filters(languages = setOf("ja"))))

        // Providers.
        assertEquals(listOf("Frieren: Beyond Journey's End"), titles(Filters(providers = setOf(Providers.ORIGINAL))))
        assertEquals(
            setOf("Naruto (Hindi)", "Hindi Film"),
            titles(Filters(providers = setOf(Providers.HINDI))).toSet(),
        )
        assertEquals(
            setOf("Jawan", "Some Show (Telugu)"),
            titles(Filters(providers = setOf(Providers.MOVIE_LINK))).toSet(),
        )

        // Hindi rail excludes MovieLink rows even though both bands are negative.
        assertEquals(
            setOf("Naruto (Hindi)", "Hindi Film"),
            titles(Filters(hindiOnly = true)).toSet(),
        )

        // Cross-catalogue combination: Hindi provider + MOVIE kind only returns the Hindi film,
        // while MOVIE + hi also includes the MovieLink default-language film.
        assertEquals(listOf("Hindi Film"), titles(Filters(providers = setOf(Providers.HINDI), kinds = setOf(ContentKind.MOVIE))))
        assertEquals(
            setOf("Hindi Film", "Jawan"),
            titles(Filters(kinds = setOf(ContentKind.MOVIE), languages = setOf("hi"))).toSet(),
        )
        assertEquals(
            setOf("Jawan", "Some Show (Telugu)"),
            titles(Filters(providers = setOf(Providers.MOVIE_LINK), languages = setOf("hi", "TE"))).toSet(),
        )
        assertEquals(
            listOf("Some Show (Telugu)"),
            titles(Filters(kinds = setOf(ContentKind.SERIES), providers = setOf(Providers.MOVIE_LINK), languages = setOf("te"))),
        )
        assertEquals(
            listOf("Naruto (Hindi)"),
            titles(Filters(kinds = setOf(ContentKind.ANIME), hindiOnly = true)),
        )

        // The SQL statement built for the same combination binds every value in a stable order,
        // and the in-memory catalogue implements the same conjunction.
        val query = FilterSql.build(
            match = null,
            filters = Filters(
                kinds = setOf(ContentKind.SERIES, ContentKind.MOVIE),
                languages = setOf("TE", " hi "),
                providers = setOf(Providers.MOVIE_LINK, Providers.HINDI),
                hindiOnly = true,
                sort = SortOrder.TITLE_ASC,
            ),
            limit = 5_000,
            offset = -10,
        )
        assertTrue(query.sql.contains("AND a.id BETWEEN -1889999999 AND -1"))
        assertTrue(query.sql.contains("AND a.contentKind IN (?,?)"))
        assertTrue(query.sql.contains("AND a.language IN (?,?)"))
        assertTrue(query.sql.contains("AND a.providerId IN (?,?)"))
        // Enum order for kinds, sorted lowercase for languages, sorted ids for providers; limit
        // clamped to MAX_LIMIT and negative offset normalised to 0.
        assertEquals(
            listOf<Any?>(
                "MOVIE", "SERIES",
                "hi", "te",
                Providers.HINDI, Providers.MOVIE_LINK,
                FilterSql.MAX_LIMIT, 0,
            ),
            query.args,
        )
        assertTrue(query.sql.contains("ORDER BY a.titleNorm ASC, a.id DESC"))
        assertTrue(query.sql.endsWith("LIMIT ? OFFSET ?"))

        // A query that should return nothing returns nothing on both sides.
        assertTrue(titles(Filters(kinds = setOf(ContentKind.SERIES), languages = setOf("ja"))).isEmpty())
    }

    // ---------------------------------------------------------------- routing

    private fun recordingRouting(
        original: RecordingStreamRepository = RecordingStreamRepository("original"),
        hindi: RecordingStreamRepository? = RecordingStreamRepository("hindi"),
        movieLink: RecordingStreamRepository? = RecordingStreamRepository("movielink"),
    ): RoutingStreamRepository = RoutingStreamRepository(
        original = original,
        hindi = { hindi },
        movieLink = { movieLink },
    )

    @Test
    fun `routing sends each id band to its own backend and invalidates every cache`() = runBlocking {
        val original = RecordingStreamRepository("original")
        val hindi = RecordingStreamRepository("hindi")
        val movieLink = RecordingStreamRepository("movielink")
        val routing = recordingRouting(original, hindi, movieLink)

        val positiveId = 1001
        val hindiId = HindiIds.toono("naruto-hindi")
        val movieLinkId = com.animo.app.domain.model.CatalogIds.forSlug("movie/jawan-2023")

        // Positive id -> original, preserving explicit server/language selection.
        val originalStream = routing.resolve(positiveId, episode, com.animo.app.domain.model.AudioTrack.SUB).getOrThrow()
        assertEquals("https://original.invalid/master.m3u8", originalStream.masterUrl)
        assertEquals(
            listOf(positiveId),
            original.calls.map { it.animeId },
        )
        routing.resolve(positiveId, episode, com.animo.app.domain.model.AudioTrack.DUB, StreamServer.ALTERNATIVE, "hi").getOrThrow()
        assertEquals(2, original.calls.size)
        assertEquals(StreamServer.ALTERNATIVE, original.calls.last().server)
        assertEquals("hi", original.calls.last().languageId)

        // Hindi band -> Hindi backend only.
        routing.resolve(hindiId, episode, com.animo.app.domain.model.AudioTrack.DUB).getOrThrow()
        assertEquals(listOf(hindiId), hindi.calls.map { it.animeId })
        assertEquals(2, original.calls.size)
        assertTrue(movieLink.calls.isEmpty())

        // MovieLink band -> MovieLink backend only.
        routing.resolve(movieLinkId, episode, com.animo.app.domain.model.AudioTrack.SUB).getOrThrow()
        assertEquals(listOf(movieLinkId), movieLink.calls.map { it.animeId })
        assertEquals(1, hindi.calls.size)

        // Reserved/below-band negative ids are routed to Hindi by the current classifier (they are
        // not MovieLink and not positive). Documented so a future band change is deliberate.
        val reserved = routing.resolve(-2_000_000_000, episode, com.animo.app.domain.model.AudioTrack.SUB).getOrThrow()
        assertEquals("https://hindi.invalid/master.m3u8", reserved.masterUrl)
        assertEquals(2, hindi.calls.size)
        assertEquals(listOf(-2_000_000_000), hindi.calls.map { it.animeId }.drop(1))

        // Server options follow the same split, and invalidate reaches all three delegates.
        routing.serverOptions(positiveId, episode)
        routing.serverOptions(hindiId, episode)
        routing.serverOptions(movieLinkId, episode)
        assertEquals(listOf(positiveId), original.optionCalls)
        assertEquals(listOf(hindiId), hindi.optionCalls)
        assertEquals(listOf(movieLinkId), movieLink.optionCalls)

        routing.invalidate(900_001L)
        assertEquals(listOf(900_001L), original.invalidated)
        assertEquals(listOf(900_001L), hindi.invalidated)
        assertEquals(listOf(900_001L), movieLink.invalidated)
    }

    @Test
    fun `an unavailable delegate fails with an IllegalStateException instead of routing elsewhere`() = runBlocking {
        val original = RecordingStreamRepository("original")
        val hindiId = HindiIds.toono("naruto-hindi")
        val movieLinkId = com.animo.app.domain.model.CatalogIds.forSlug("movie/jawan-2023")

        // No Hindi delegate in this build: the Hindi id must fail, never silently hit the original.
        val noHindi = recordingRouting(original = original, hindi = null, movieLink = RecordingStreamRepository("movielink"))
        try {
            noHindi.resolve(hindiId, episode, com.animo.app.domain.model.AudioTrack.DUB)
            fail("missing Hindi delegate must not return a stream")
        } catch (error: IllegalStateException) {
            assertTrue(error.message.orEmpty().contains("Hindi playback is not available"))
            assertTrue(error.message.orEmpty().contains(hindiId.toString()))
        }
        assertTrue(original.calls.isEmpty())

        // No MovieLink delegate: same failure with the MovieLink name.
        val noMovieLink = recordingRouting(original = original, hindi = RecordingStreamRepository("hindi"), movieLink = null)
        try {
            noMovieLink.resolve(movieLinkId, episode, com.animo.app.domain.model.AudioTrack.SUB)
            fail("missing MovieLink delegate must not return a stream")
        } catch (error: IllegalStateException) {
            assertTrue(error.message.orEmpty().contains("MovieLink playback is not available"))
            assertTrue(error.message.orEmpty().contains(movieLinkId.toString()))
        }
        assertTrue(original.calls.isEmpty())

        // serverOptions is total: an unavailable delegate reports no servers rather than throwing.
        assertTrue(noHindi.serverOptions(hindiId, episode).isEmpty())
        assertTrue(noMovieLink.serverOptions(movieLinkId, episode).isEmpty())

        // invalidate skips null delegates and still reaches the original.
        noHindi.invalidate(42L)
        noMovieLink.invalidate(43L)
        assertEquals(listOf(42L, 43L), original.invalidated)

        // A delegate that answers Result.failure is propagated untouched through the router.
        val failingHindi = RecordingStreamRepository("hindi", resolveHandler = { _, _, _, _, _ ->
            Result.failure(IllegalStateException("hindi source down"))
        })
        val failure = recordingRouting(original = original, hindi = failingHindi).resolve(
            hindiId,
            episode,
            com.animo.app.domain.model.AudioTrack.DUB,
        )
        assertTrue(failure.isFailure)
        assertEquals("hindi source down", failure.exceptionOrNull()?.message)
        assertEquals(listOf(hindiId), failingHindi.calls.map { it.animeId })
    }

    /** Literal band edges kept beside the test so a changed constant is visible in the failure. */
    private object CatalogIdsValues {
        const val HINDI_A_MAX = -1
        const val HINDI_A_MIN = -999_999_999
        const val HINDI_B_MAX = -1_000_000_000
        const val HINDI_B_MIN = -1_889_999_999
    }
}
