package com.animo.app.userflow

import com.animo.app.data.local.entity.ProviderPrefEntity
import com.animo.app.data.sync.ProviderSync
import com.animo.app.data.sync.SyncDisabledException
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.Providers
import com.animo.app.domain.model.SyncMode
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * Journey 6 — provider management.
 *
 * Auto / Manual / Off per provider; Off refuses before any work; a broken preference table fails
 * closed; per-provider sync forwards progress; one provider failing does not stop the next.
 */
class ProviderManagementJourneyTest {

    private lateinit var dao: FakeProviderPrefDao
    private lateinit var sync: ProviderSync
    private val logs = mutableListOf<String>()

    @Before
    fun setUp() {
        dao = FakeProviderPrefDao()
        sync = ProviderSync(prefs = dao, log = { logs += it })
    }

    @After
    fun tearDown() {
        resetHindiCatalog(previous = initialHindiCatalog)
    }

    private companion object {
        val initialHindiCatalog: Any? = readHindiCatalog()

        fun readHindiCatalog(): Any? {
            val field = ServiceLocator::class.java.getDeclaredField("hindiCatalogRef")
            field.isAccessible = true
            return (field.get(ServiceLocator) as? AtomicReference<*>)?.get()
        }

        fun resetHindiCatalog(previous: Any?) {
            val field = ServiceLocator::class.java.getDeclaredField("hindiCatalogRef")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val ref = field.get(ServiceLocator) as AtomicReference<Any?>
            ref.set(previous)
        }
    }

    private fun registerHindi(catalog: FakeHindiCatalog) {
        ServiceLocator.registerHindiCatalog(catalog)
    }

    // ---------------------------------------------------------------- modes

    @Test
    fun `fresh install defaults to auto and choosing the default resets the row`() = runBlocking {
        Providers.ALL.forEach { spec ->
            // Built-in catalogues synced automatically before the preference existed; catalogues
            // added later (the drama catalogue) default to Manual until the viewer opts in.
            val expected = if (spec.id == Providers.KISSKH) SyncMode.MANUAL else SyncMode.AUTO
            assertEquals(spec.id, expected, sync.syncMode(spec.id))
            assertEquals(spec.id, spec.defaultSyncMode, expected)
        }
        assertTrue(dao.rows.value.isEmpty())

        // Manual is stored (it differs from the compiled-in default).
        sync.setMode(Providers.ORIGINAL, SyncMode.MANUAL)
        assertEquals(SyncMode.MANUAL, sync.syncMode(Providers.ORIGINAL))
        assertEquals("MANUAL", dao.rows.value.getValue(Providers.ORIGINAL).syncMode)

        // Returning to the default is a reset, not a stored preference.
        sync.setMode(Providers.ORIGINAL, SyncMode.AUTO)
        assertEquals(SyncMode.AUTO, sync.syncMode(Providers.ORIGINAL))
        assertFalse(Providers.ORIGINAL in dao.rows.value)
        assertTrue(dao.rows.value.isEmpty())

        // Every provider owns its own row and mode.
        sync.setMode(Providers.HINDI, SyncMode.OFF)
        sync.setMode(Providers.MOVIE_LINK, SyncMode.MANUAL)
        assertEquals(SyncMode.AUTO, sync.syncMode(Providers.ORIGINAL))
        assertEquals(SyncMode.OFF, sync.syncMode(Providers.HINDI))
        assertEquals(SyncMode.MANUAL, sync.syncMode(Providers.MOVIE_LINK))
        assertEquals(setOf(Providers.HINDI, Providers.MOVIE_LINK), dao.rows.value.keys)
    }

    @Test
    fun `manual refresh list includes auto and manual providers but excludes off and unavailable`() = runBlocking {
        // Only the original catalogue is available until a Hindi catalogue is registered.
        assertEquals(listOf(Providers.ORIGINAL), sync.manualProviderIds())

        registerHindi(FakeHindiCatalog())
        assertTrue(Providers.HINDI in sync.manualProviderIds())

        // Manual is still refresheable by an explicit user action; Off is refused.
        sync.setMode(Providers.ORIGINAL, SyncMode.MANUAL)
        sync.setMode(Providers.HINDI, SyncMode.MANUAL)
        assertEquals(
            listOf(Providers.ORIGINAL, Providers.HINDI),
            sync.manualProviderIds(),
        )

        sync.setMode(Providers.HINDI, SyncMode.OFF)
        assertEquals(listOf(Providers.ORIGINAL), sync.manualProviderIds())
        // Auto list is unchanged: Off and Manual are both absent from the nightly fan-out.
        assertFalse(Providers.ORIGINAL in sync.autoProviderIds())
        assertFalse(Providers.HINDI in sync.autoProviderIds())
    }

    @Test
    fun `corrupt or unreadable preferences fail closed to manual`() = runBlocking {
        // A corrupt stored value fails closed to Manual. (Current production behaviour does not log
        // the corrupt-value branch; only the unreadable-table branch below logs.)
        dao.put(ProviderPrefEntity(Providers.ORIGINAL, "banana"))
        assertEquals(SyncMode.MANUAL, sync.syncMode(Providers.ORIGINAL))

        // Spelling differences and whitespace from a stored row still parse.
        dao.put(ProviderPrefEntity(Providers.ORIGINAL, " auto "))
        assertEquals(SyncMode.AUTO, sync.syncMode(Providers.ORIGINAL))
        dao.put(ProviderPrefEntity(Providers.ORIGINAL, "off"))
        assertEquals(SyncMode.OFF, sync.syncMode(Providers.ORIGINAL))

        // A database read error must not silently promote a provider to Auto.
        dao.failReads = true
        logs.clear()
        assertEquals(SyncMode.MANUAL, sync.syncMode(Providers.HINDI))
        assertTrue(logs.any { it.contains(Providers.HINDI) && it.contains("preference unreadable") })

        // The worker path propagates a read error so it can retry instead of skipping the night.
        try {
            sync.autoProviderIds()
            fail("autoProviderIds must not swallow a preference read failure")
        } catch (_: IOException) {
            // expected
        }
    }

    @Test
    fun `a mode write error propagates instead of pretending it saved`() = runBlocking {
        dao.failWrites = true
        try {
            sync.setMode(Providers.HINDI, SyncMode.OFF)
            fail("a failed write must reach the caller")
        } catch (_: IOException) {
            // expected
        }
        assertTrue(dao.rows.value.isEmpty())
    }

    // ---------------------------------------------------------------- off / unknown

    @Test
    fun `off refuses sync before touching the provider`() = runBlocking {
        val hindi = FakeHindiCatalog(result = Result.success(5))
        registerHindi(hindi)
        sync.setMode(Providers.HINDI, SyncMode.OFF)

        val progress = mutableListOf<Pair<Int, Int>>()
        val result = sync.sync(Providers.HINDI, force = true) { done, total -> progress += done to total }

        val error = result.exceptionOrNull()
        assertTrue(error is SyncDisabledException)
        assertEquals(Providers.HINDI, (error as SyncDisabledException).providerId)
        assertEquals(0, hindi.syncCalls)
        assertTrue(progress.isEmpty())
        assertTrue(logs.any { it.contains("sync is off") })

        // The original provider can be switched off the same way; no ServiceLocator work happens.
        sync.setMode(Providers.ORIGINAL, SyncMode.OFF)
        val originalResult = sync.sync(Providers.ORIGINAL, force = false) { _, _ -> }
        assertTrue(originalResult.exceptionOrNull() is SyncDisabledException)
    }

    @Test
    fun `an unknown provider fails with an argument error without calling anything`() = runBlocking {
        val result = sync.sync("not-a-provider", force = true) { _, _ -> fail("progress must not be emitted") }

        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(dao.rows.value.isEmpty())
        assertTrue(logs.isEmpty())
    }

    // ---------------------------------------------------------------- per-provider sync

    @Test
    fun `per-provider sync forwards progress and a failure stays on that provider`() = runBlocking {
        val hindi = FakeHindiCatalog(
            result = Result.success(2),
            ticks = listOf(1 to 3, 2 to 3, 3 to 3),
            count = 7,
        )
        registerHindi(hindi)

        val progress = mutableListOf<Pair<Int, Int>>()
        val ok = sync.sync(Providers.HINDI, force = true) { done, total -> progress += done to total }

        assertEquals(2, ok.getOrThrow())
        assertEquals(1, hindi.syncCalls)
        assertEquals(true, hindi.lastForce)
        assertTrue(progress.isNotEmpty())
        assertEquals(3 to 3, progress.last())

        // A failure on one provider does not leak a message that could carry a hostname.
        logs.clear()
        hindi.result = Result.failure(IOException("secret-host.internal refused"))
        hindi.ticks = emptyList()
        val failed = sync.sync(Providers.HINDI, force = false) { _, _ -> }

        assertTrue(failed.isFailure)
        assertTrue(failed.exceptionOrNull() is IOException)
        assertEquals(false, hindi.lastForce)
        assertEquals(2, hindi.syncCalls)
        // The delegate returned Result.failure rather than throwing; ProviderSync only logs the
        // exception path, so assert no transport detail leaked into the log either way.
        assertFalse(logs.any { it.contains("secret-host") })
    }

    @Test
    fun `auto provider list follows the viewer modes and one failing provider does not stop the others`() = runBlocking {
        val hindi = FakeHindiCatalog(result = Result.success(2))
        registerHindi(hindi)

        // All built-ins default to Auto; MovieLink is not wired in this build.
        assertEquals(listOf(Providers.ORIGINAL, Providers.HINDI), sync.autoProviderIds())

        sync.setMode(Providers.HINDI, SyncMode.MANUAL)
        assertEquals(listOf(Providers.ORIGINAL), sync.autoProviderIds())
        sync.setMode(Providers.HINDI, SyncMode.OFF)
        assertEquals(listOf(Providers.ORIGINAL), sync.autoProviderIds())
        sync.setMode(Providers.ORIGINAL, SyncMode.MANUAL)
        assertTrue(sync.autoProviderIds().isEmpty())

        // Back to Auto for both: simulate one nightly fan-out tick.
        sync.setMode(Providers.ORIGINAL, SyncMode.AUTO)
        sync.setMode(Providers.HINDI, SyncMode.AUTO)
        val ids = sync.autoProviderIds()
        assertEquals(listOf(Providers.ORIGINAL, Providers.HINDI), ids)

        val outcomes = LinkedHashMap<String, Result<Int>>()
        for (id in ids) {
            outcomes[id] = sync.sync(id, force = false) { _, _ -> }
        }

        // The original catalogue cannot run in this JVM (no container/database), yet Hindi still ran.
        assertTrue(outcomes.getValue(Providers.ORIGINAL).isFailure)
        assertEquals(2, outcomes.getValue(Providers.HINDI).getOrThrow())
        assertEquals(1, hindi.syncCalls)
        // A provider that is not wired in the build is refused cleanly, not crashed on.
        val movie = sync.sync(Providers.MOVIE_LINK, force = false) { _, _ -> }
        assertTrue(movie.exceptionOrNull() is IllegalStateException)
    }
}
