package xyz.robinroy.appblock

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of the forced update (Storage's "updates"): reading versions, which is older, when to ask, what a wall says. */
class UpdateTest {

    // ---- reading a version ----

    @Test
    fun `a version is its numbers`() {
        assertEquals(listOf(2, 9, 0), Storage.versionParts("2.9.0"))
        assertEquals(listOf(2, 10), Storage.versionParts("2.10"))
        assertEquals(listOf(3), Storage.versionParts("3"))
        assertEquals(listOf(1, 2, 3, 4), Storage.versionParts("1.2.3.4"))
        assertEquals(listOf(2, 9, 0), Storage.versionParts(" 2.9.0\n"))
    }

    @Test
    fun `a build's suffix is not part of it`() {
        // The "local" build's version: the release it was built from.
        assertEquals(listOf(2, 9, 0), Storage.versionParts("2.9.0-local"))
    }

    @Test
    fun `what isn't a version is nothing`() {
        for (bad in listOf(null, "", " ", "v2.9.0", "2.9.", ".9", "2..9", "latest", "2.9.x", "1.2.3.4.5", "-1.2", "12345678.0", "2,9"))
            assertNull("'$bad' was read as a version", Storage.versionParts(bad))
    }

    // ---- which is older ----

    @Test
    fun `a build older than the oldest allowed is too old`() {
        assertTrue(Storage.tooOld("2.8.0", "2.9.0"))
        assertTrue(Storage.tooOld("2.8.9", "2.9.0"))
        assertTrue(Storage.tooOld("1.99.99", "2.0.0"))
        assertTrue(Storage.tooOld("2.9.0", "2.9.1"))
    }

    @Test
    fun `the oldest allowed and anything newer are fine`() {
        assertFalse(Storage.tooOld("2.9.0", "2.9.0"))
        assertFalse(Storage.tooOld("2.9.1", "2.9.0"))
        assertFalse(Storage.tooOld("3.0.0", "2.9.9"))
    }

    @Test
    fun `numbers are compared as numbers, not as text`() {
        // As text "2.10.0" sorts before "2.9.0".
        assertTrue(Storage.tooOld("2.9.0", "2.10.0"))
        assertFalse(Storage.tooOld("2.10.0", "2.9.0"))
        assertFalse(Storage.tooOld("10.0.0", "9.9.9"))
    }

    @Test
    fun `a missing number is a zero`() {
        assertFalse(Storage.tooOld("2.9", "2.9.0"))
        assertFalse(Storage.tooOld("2.9.0", "2.9"))
        assertTrue(Storage.tooOld("2.9", "2.9.1"))
        assertTrue(Storage.tooOld("2", "2.0.1"))
    }

    @Test
    fun `the local build is as old as the release it was built from`() {
        assertFalse(Storage.tooOld("2.9.0-local", "2.9.0"))
        assertTrue(Storage.tooOld("2.8.0-local", "2.9.0"))
    }

    @Test
    fun `nothing known, or nothing readable, is never too old`() {
        // Asking for an update there is none of is worse than not asking.
        assertFalse(Storage.tooOld("2.8.0", null))
        assertFalse(Storage.tooOld("2.8.0", ""))
        assertFalse(Storage.tooOld("2.8.0", "soon"))
        assertFalse(Storage.tooOld(null, "2.9.0"))
        assertFalse(Storage.tooOld("dev", "2.9.0"))
    }

    // ---- the server's answer ----

    @Test
    fun `the server's answer is its minVersion`() {
        assertEquals("2.9.0", Storage.minVersionFrom("""{"minVersion":"2.9.0"}"""))
        assertEquals("2.9.0", Storage.minVersionFrom("""{ "minVersion": " 2.9.0 ", "more": 1 }"""))
    }

    @Test
    fun `an answer without a plain version is no answer`() {
        for (bad in listOf(null, "", "not json", "{}", """{"minVersion":""}""", """{"minVersion":"latest"}""",
            """{"minVersion":"2.9.0-beta"}""", """{"minVersion":null}""", """{"error":"unavailable"}""", """["2.9.0"]""",
            "<html>Sign in to the Wi-Fi</html>"))
            assertNull("'$bad' was taken for an answer", Storage.minVersionFrom(bad))
    }

    // ---- when to ask ----

    private val minute = 60_000L
    private val hour = 60 * minute
    private val now = 1_800_000_000_000L

    @Test
    fun `a phone that never heard asks at once`() {
        assertTrue(Storage.updateCheckDue(0, now, tooOld = false, opened = false))
        assertTrue(Storage.updateCheckDue(0, now, tooOld = false, opened = true))
    }

    @Test
    fun `a build that's allowed asks again after four hours`() {
        for (opened in listOf(false, true)) {
            assertFalse(Storage.updateCheckDue(now - 4 * hour + 1, now, tooOld = false, opened = opened))
            assertTrue(Storage.updateCheckDue(now - 4 * hour, now, tooOld = false, opened = opened))
        }
        assertEquals(4 * hour, Storage.UPDATE_CHECK_MS)
    }

    @Test
    fun `too old, the blocker's timer asks every hour`() {
        assertFalse(Storage.updateCheckDue(now - hour + 1, now, tooOld = true, opened = false))
        assertTrue(Storage.updateCheckDue(now - hour, now, tooOld = true, opened = false))
    }

    @Test
    fun `too old, Moly opened asks again a minute after the last answer`() {
        // So a number set too high by mistake is gone the next time Moly is looked at.
        assertFalse(Storage.updateCheckDue(now - minute + 1, now, tooOld = true, opened = true))
        assertTrue(Storage.updateCheckDue(now - minute, now, tooOld = true, opened = true))
    }

    @Test
    fun `a clock put back doesn't silence it`() {
        assertTrue(Storage.updateCheckDue(now + hour, now, tooOld = false, opened = false))
    }

    // ---- the wall ----

    @Test
    fun `only a full-size wall over a spent app or a feed asks for the update`() {
        assertTrue(Storage.wallAsksToUpdate(true, Storage.WallSize.FULL, Storage.WallKind.SPENT))
        assertTrue(Storage.wallAsksToUpdate(true, Storage.WallSize.FULL, Storage.WallKind.FEED))
        // Strict mode's wall is over Settings: it stays as it is.
        assertFalse(Storage.wallAsksToUpdate(true, Storage.WallSize.FULL, Storage.WallKind.STRICT))
        // No room in split screen or over a pop-up.
        for (kind in Storage.WallKind.entries) {
            assertFalse(Storage.wallAsksToUpdate(true, Storage.WallSize.COMPACT, kind))
            assertFalse(Storage.wallAsksToUpdate(true, Storage.WallSize.TINY, kind))
        }
    }

    @Test
    fun `no wall asks while the build is allowed`() {
        for (size in Storage.WallSize.entries) for (kind in Storage.WallKind.entries)
            assertFalse(Storage.wallAsksToUpdate(false, size, kind))
    }

    // ---- the number on the server ----

    /** `key = "value"` in app/build.gradle.kts. */
    private fun gradleValue(key: String): String =
        Regex("""$key\s*=\s*"([^"]+)"""").find(File("build.gradle.kts").readText())!!.groupValues[1]

    @Test
    fun `the server's oldest allowed version is one that exists`() {
        // MIN_VERSION above the app's own version would ask every phone for
        // an update nobody can get. The site is published only after these
        // tests pass, so a slip of the keyboard stops here.
        val worker = File("../server/wrangler.jsonc").readLines()
            .joinToString("\n") { it.replace(Regex("""^\s*//.*$"""), "") }
        val min = Regex(""""MIN_VERSION"\s*:\s*"([^"]*)"""").find(worker)?.groupValues?.get(1)
        val own = gradleValue("versionName")
        assertTrue("server/wrangler.jsonc sets no MIN_VERSION that is a plain version: '$min'",
            min != null && '-' !in min && Storage.versionParts(min) != null)
        assertFalse("MIN_VERSION $min is newer than the app's own version $own: no phone could update to it",
            Storage.tooOld(own, min))
    }

    @Test
    fun `the app asks the address the server answers on`() {
        // Update.fetchFromServer and server/src/index.ts name the path each on its own.
        assertTrue(File("../server/src/index.ts").readText().contains("""app.get("/api/min-version""""))
        assertTrue(File("src/main/java/xyz/robinroy/appblock/Update.kt").readText().contains("/api/min-version"))
    }
}
