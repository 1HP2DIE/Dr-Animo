package com.animo.app.userflow

import android.content.Context
import android.content.ContextWrapper
import com.animo.app.data.update.FeedChange
import com.animo.app.data.update.FeedRelease
import com.animo.app.data.update.LatestRelease
import com.animo.app.data.update.UpdateCenter
import com.animo.app.data.update.UpdateFeed
import com.animo.app.data.update.toRelease
import com.animo.app.ui.changelog.ChangeKind
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Journey 7 — update centre.
 *
 * The feed is parsed defensively, version comparison is numeric (by versionCode), a prompt shows
 * once per version, and "Later" silences exactly that version until a newer release appears.
 */
class UpdateCenterJourneyTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /**
     * [UpdateCenter]'s constructor only stores the application context, and its network client is
     * built lazily; no DataStore read or socket happens until `feed()`/`dismiss()` is called. This
     * lets the journey exercise the real pure decision methods on the JVM.
     */
    private class FakeAndroidContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    private fun updateCenter(): UpdateCenter {
        val constructor = UpdateCenter::class.java.getDeclaredConstructor(Context::class.java)
        constructor.isAccessible = true
        return constructor.newInstance(FakeAndroidContext())
    }

    private fun release(version: String, code: Int) = FeedRelease(
        version = version,
        versionCode = code,
        date = "1 Dec 2026",
        headline = "Release $version",
        changes = listOf(FeedChange("NEW", "Change in $version")),
    )

    private fun feed(latestVersion: String?, latestCode: Int, vararg releases: FeedRelease) = UpdateFeed(
        schema = 1,
        generated = "2026-12-01T00:00:00Z",
        repo = "1HP2DIE/Dr-Animo",
        latest = latestVersion?.let {
            LatestRelease(
                version = it,
                versionCode = latestCode,
                date = "1 Dec 2026",
                headline = "Headline",
                apkUrl = "https://example.invalid/Animo-$it.apk",
                sizeBytes = 12_345_678L,
                releaseUrl = "https://example.invalid/r",
            )
        },
        releases = releases.toList(),
    )

    // ---------------------------------------------------------------- feed parsing

    @Test
    fun `the feed parses defensively and drops unusable change rows`() {
        val sample = """
            {
              "schema": 1,
              "generated": "2026-11-20T05:42:39Z",
              "repo": "1HP2DIE/Dr-Animo",
              "fieldFromTheFuture": {"nested": [1, 2, 3]},
              "latest": {
                "version": "1.14.0",
                "versionCode": 25,
                "date": "10 Dec 2026",
                "headline": "Faster starts.",
                "apkUrl": "https://example.invalid/Animo-1.14.0.apk",
                "sizeBytes": 1234567,
                "releaseUrl": "https://example.invalid/r"
              },
              "releases": [
                {
                  "version": "1.14.0",
                  "versionCode": 25,
                  "tag": "v1.14.0",
                  "date": "10 Dec 2026",
                  "headline": "Faster starts.",
                  "changes": [
                    {"kind": "NEW", "text": "A new shelf"},
                    {"kind": "fixed", "text": "A reopened bug"},
                    {"kind": "SOMETHING", "text": "unknown kind"},
                    {"kind": "FIXED", "text": "   "}
                  ]
                },
                {"version": "1.9.0", "versionCode": 21, "changes": []}
              ]
            }
        """.trimIndent()

        val parsed = json.decodeFromString<UpdateFeed>(sample)

        assertEquals("1.14.0", parsed.latest?.version)
        assertEquals(25, parsed.latest?.versionCode)
        assertEquals(1_234_567L, parsed.latest?.sizeBytes)
        assertEquals(2, parsed.releases.size)

        val release = parsed.releases.first().toRelease()
        assertEquals("1.14.0", release.version)
        assertEquals(2, release.changes.size)
        assertEquals(ChangeKind.NEW, release.changes[0].kind)
        assertEquals("A new shelf", release.changes[0].text)
        assertEquals(ChangeKind.FIXED, release.changes[1].kind)
        assertEquals("A reopened bug", release.changes[1].text)

        // A feed without a latest block or with no releases is not an update.
        val empty = json.decodeFromString<UpdateFeed>("""{"releases": []}""")
        assertNull(empty.latest)
        assertTrue(empty.releases.isEmpty())
    }

    // ---------------------------------------------------------------- once per version

    @Test
    fun `newer releases are ordered by version code not version text`() {
        val center = updateCenter()
        val current = center.currentVersionCode
        val feed = feed(
            latestVersion = "2.10.0",
            latestCode = current + 10,
            release("2.10.0", current + 10),
            release("2.9.0", current + 9),
            release("1.10.0", current - 1),
            release("1.9.0", current - 2),
        )

        val newer = center.newerReleases(feed)

        assertEquals(listOf("2.10.0", "2.9.0"), newer.map { it.version })
        assertEquals(listOf(current + 10, current + 9), feed.releases.filter { it.versionCode > current }.sortedByDescending { it.versionCode }.map { it.versionCode })
        // 1.10.0 > 1.9.0 as numbers, but both are older than the running build here.
        assertEquals("2.10.0", newer.first().version)
        assertTrue(newer.all { it.changes.isNotEmpty() })
    }

    @Test
    fun `the prompt shows once per version and Later silences exactly that version`() {
        val center = updateCenter()
        val current = center.currentVersionCode
        assertTrue(current > 0)
        assertTrue(center.currentVersionName.isNotBlank())

        val first = feed(
            latestVersion = "2.0.0",
            latestCode = current + 2,
            release("2.0.0", current + 2),
            release("1.9.0", current + 1),
            release("1.0.0", current),
        )

        // First launch on the new feed: prompt appears.
        assertTrue(center.isUpdateAvailable(first, dismissed = null))

        // "Later" stores the version; refreshing the same feed stays quiet.
        val dismissed = first.latest!!.version
        assertFalse(center.isUpdateAvailable(first, dismissed))
        assertFalse(center.isUpdateAvailable(first, dismissed))

        // A different older dismissal does not silence this version.
        assertTrue(center.isUpdateAvailable(first, dismissed = "1.9.0"))

        // The next release prompts again even though the previous one was dismissed.
        val next = feed(
            latestVersion = "2.1.0",
            latestCode = current + 3,
            release("2.1.0", current + 3),
            release("2.0.0", current + 2),
        )
        assertTrue(center.isUpdateAvailable(next, dismissed = "2.0.0"))
        assertFalse(center.isUpdateAvailable(next, dismissed = "2.1.0"))

        // A feed whose latest is this build (or older) never prompts, dismissed or not.
        val same = feed(latestVersion = "1.0.0", latestCode = current, release("1.0.0", current))
        assertFalse(center.isUpdateAvailable(same, dismissed = null))
        val older = feed(latestVersion = "0.9.0", latestCode = current - 1, release("0.9.0", current - 1))
        assertFalse(center.isUpdateAvailable(older, dismissed = null))

        // No feed / no latest block is the silent path.
        assertFalse(center.isUpdateAvailable(null, dismissed = null))
        assertFalse(center.isUpdateAvailable(feed(latestVersion = null, latestCode = 0), dismissed = null))
        assertTrue(center.newerReleases(null).isEmpty())
        assertTrue(center.newerReleases(same).isEmpty())
    }
}
