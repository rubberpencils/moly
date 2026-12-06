package xyz.robinroy.appblock

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.robinroy.appblock.Storage.Count
import java.util.TimeZone

/**
 * The usage counts (Storage's "usage counts"): which day a moment belongs
 * to, what is kept, which days are sent and when, what the server's answer
 * means, and the report itself.
 */
class TelemetryTest {

    private val india = TimeZone.getTimeZone("Asia/Kolkata")
    private val utc = TimeZone.getTimeZone("UTC")
    private val hour = 60 * 60_000L

    /** 6 December 2026, 11:13 UTC: 4:43 pm in India. */
    private val then = 1_796_555_580_000L

    // ---- which day ----

    @Test
    fun `a moment's day is the phone's own calendar day`() {
        assertEquals("2026-12-06", Storage.dayOf(then, utc))
        assertEquals("2026-12-06", Storage.dayOf(then, india))
        // 8 pm UTC is already tomorrow in India, and still yesterday in Los Angeles at 6 am UTC.
        assertEquals("2026-12-07", Storage.dayOf(then + 9 * hour, india))
        assertEquals("2026-12-06", Storage.dayOf(then + 9 * hour, utc))
        assertEquals("2026-12-05", Storage.dayOf(then - 6 * hour, TimeZone.getTimeZone("America/Los_Angeles")))
    }

    @Test
    fun `a day is written the same whatever the phone's language`() {
        val was = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            assertEquals("2026-12-06", Storage.dayOf(then, utc))
        } finally { java.util.Locale.setDefault(was) }
    }

    // ---- counting ----

    @Test
    fun `a count is added to its day`() {
        var days = Storage.counted(emptyMap(), "2026-12-06", Count.WALLS)
        days = Storage.counted(days, "2026-12-06", Count.WALLS)
        days = Storage.counted(days, "2026-12-06", Count.APP_OPENS)
        days = Storage.counted(days, "2026-12-07", Count.FEED_WALLS, 3)
        assertEquals(mapOf(
            "2026-12-06" to mapOf(Count.WALLS to 2, Count.APP_OPENS to 1),
            "2026-12-07" to mapOf(Count.FEED_WALLS to 3)), days)
    }

    @Test
    fun `a day Moly ran on is kept with nothing counted`() {
        val days = Storage.counted(emptyMap(), "2026-12-06")
        assertEquals(mapOf("2026-12-06" to emptyMap<Count, Int>()), days)
        // Marked again, or with a count of none, it's the same day.
        assertEquals(days, Storage.counted(days, "2026-12-06"))
        assertEquals(days, Storage.counted(days, "2026-12-06", Count.WALLS, 0))
        // And marking a day leaves what was counted on it.
        val counted = Storage.counted(days, "2026-12-06", Count.WALLS)
        assertEquals(counted, Storage.counted(counted, "2026-12-06"))
    }

    @Test
    fun `only the newest year of days is kept`() {
        var days = emptyMap<String, Map<Count, Int>>()
        // 400 days in a row from 1 January 2027, each with a wall.
        val start = 1_798_761_600_000L
        repeat(400) { days = Storage.counted(days, Storage.dayOf(start + it * 24 * hour, utc), Count.WALLS) }
        assertEquals(Storage.TELEMETRY_KEEP_DAYS, days.size)
        assertEquals(365, Storage.TELEMETRY_KEEP_DAYS)
        assertFalse("2027-01-01" in days)
        assertEquals(Storage.dayOf(start + 35 * 24 * hour, utc), days.keys.min())
        assertEquals(Storage.dayOf(start + 399 * 24 * hour, utc), days.keys.max())
    }

    // ---- which days go, and when ----

    @Test
    fun `the days that are over are sent, oldest first, and today waits`() {
        val days = setOf("2026-12-08", "2026-12-06", "2026-12-07")
        assertEquals(listOf("2026-12-06", "2026-12-07"), Storage.finishedDays(days, "2026-12-08"))
        assertEquals(emptyList<String>(), Storage.finishedDays(days, "2026-12-06"))
        assertEquals(listOf("2026-12-06", "2026-12-07", "2026-12-08"), Storage.finishedDays(days, "2026-12-20"))
        // A day "ahead" of today, counted while the clock was wrong, waits until it's past.
        assertEquals(emptyList<String>(), Storage.finishedDays(setOf("2027-01-01"), "2026-12-08"))
    }

    @Test
    fun `a send is due once a day is over, and not while only today is kept`() {
        assertFalse(Storage.telemetryDue(emptySet(), "2026-12-07", 0, then))
        assertFalse(Storage.telemetryDue(setOf("2026-12-07"), "2026-12-07", 0, then))
        assertTrue(Storage.telemetryDue(setOf("2026-12-06", "2026-12-07"), "2026-12-07", 0, then))
    }

    @Test
    fun `after a try, the next is an hour later at the soonest`() {
        val days = setOf("2026-12-06")
        assertFalse(Storage.telemetryDue(days, "2026-12-07", then, then + 1))
        assertFalse(Storage.telemetryDue(days, "2026-12-07", then, then + hour - 1))
        assertTrue(Storage.telemetryDue(days, "2026-12-07", then, then + hour))
        // The clock went back past the last try: it doesn't wait for it to catch up.
        assertTrue(Storage.telemetryDue(days, "2026-12-07", then, then - 5 * hour))
    }

    @Test
    fun `the server's yes and its no for good both end a day, anything else keeps it`() {
        for (status in listOf(200, 201, 204)) assertEquals(Storage.TelemetrySent.TAKEN, Storage.telemetrySent(status))
        assertEquals(Storage.TelemetrySent.REFUSED, Storage.telemetrySent(400))
        for (status in listOf(0, 301, 401, 404, 413, 415, 429, 500, 502, 503)) {
            assertEquals("$status", Storage.TelemetrySent.LATER, Storage.telemetrySent(status))
        }
    }

    // ---- what is counted, and what is said ----

    @Test
    fun `a wall is counted when it comes up, not while it stays`() {
        val spent = mapOf("a" to Storage.WallKind.SPENT)
        assertEquals(listOf(Count.WALLS), Storage.wallsToCount(emptyMap(), spent))
        assertEquals(emptyList<Count>(), Storage.wallsToCount(spent, spent))
        // Down and up again is another; so is a second app's.
        assertEquals(emptyList<Count>(), Storage.wallsToCount(spent, emptyMap()))
        assertEquals(listOf(Count.WALLS),
            Storage.wallsToCount(spent, spent + ("b" to Storage.WallKind.SPENT)))
    }

    @Test
    fun `a feed's wall is counted apart, and strict mode's not at all`() {
        val feed = mapOf("yt" to Storage.WallKind.FEED)
        assertEquals(listOf(Count.FEED_WALLS), Storage.wallsToCount(emptyMap(), feed))
        assertEquals(emptyList<Count>(),
            Storage.wallsToCount(emptyMap(), mapOf("settings" to Storage.WallKind.STRICT)))
        // The same app's wall turning from its feed's into its limit's is a new wall.
        assertEquals(listOf(Count.WALLS), Storage.wallsToCount(feed, mapOf("yt" to Storage.WallKind.SPENT)))
    }

    @Test
    fun `only the Play Store is play`() {
        assertEquals("play", Storage.installSource("com.android.vending"))
        for (other in listOf(null, "", "pc", "com.google.android.packageinstaller", "com.android.chrome")) {
            assertEquals("other", Storage.installSource(other))
        }
    }

    @Test
    fun `strict mode is said in a word`() {
        assertEquals("off", Storage.strictWord(Storage.Strict()))
        assertEquals("off", Storage.strictWord(Storage.Strict(pending = true, wayOut = Storage.WayOut.PLUG)))
        assertEquals("plug", Storage.strictWord(Storage.Strict(on = true, wayOut = Storage.WayOut.PLUG)))
        assertEquals("cooldown", Storage.strictWord(Storage.Strict(on = true, wayOut = Storage.WayOut.COOLDOWN)))
    }

    private val about = Storage.TelemetryAbout(
        installDay = "2026-11-14", appVersion = "2.9.0", appBuild = 31, androidSdk = 34,
        deviceMaker = "OnePlus", deviceModel = "CPH2401", installSource = "play",
        accessibility = true, batteryExempt = true, usageAccess = false, notifications = true,
        limitedApps = 4, shortsBlock = true, reelsBlock = false, strict = "cooldown", strictPass = true)

    @Test
    fun `a report holds the names the server reads, every count included`() {
        val body = JSONObject(Storage.telemetryBody("3f9a2b6c-1d4e-4f5a-8b7c-9d0e1f2a3b4c", "2026-12-06",
            mapOf(Count.WALLS to 12, Count.STRICT_ENDED_CODE to 1), about))
        val expected = mapOf<String, Any>(
            "senderId" to "3f9a2b6c-1d4e-4f5a-8b7c-9d0e1f2a3b4c", "day" to "2026-12-06",
            "installDay" to "2026-11-14", "appVersion" to "2.9.0", "appBuild" to 31, "androidSdk" to 34,
            "deviceMaker" to "OnePlus", "deviceModel" to "CPH2401", "installSource" to "play",
            "accessibility" to true, "batteryExempt" to true, "usageAccess" to false, "notifications" to true,
            "limitedApps" to 4, "shortsBlock" to true, "reelsBlock" to false, "strict" to "cooldown",
            "strictPass" to true,
            "appOpens" to 0, "walls" to 12, "feedWalls" to 0, "passesUsed" to 0, "strictStarted" to 0,
            "strictEndedPlug" to 0, "strictEndedCooldown" to 0, "strictEndedCode" to 1, "strictEndedOther" to 0)
        assertEquals(expected.keys, body.keys().asSequence().toSet())
        for ((name, value) in expected) assertEquals(name, value.toString(), body.get(name).toString())
    }

    @Test
    fun `the kept days round-trip through JSON`() {
        val days = mapOf(
            "2026-12-06" to mapOf(Count.WALLS to 12, Count.APP_OPENS to 3),
            "2026-12-07" to emptyMap())
        assertEquals(days, Storage.telemetryDaysFromJson(Storage.telemetryDaysToJson(days)))
        assertEquals(emptyMap<String, Map<Count, Int>>(), Storage.telemetryDaysFromJson(null))
        assertEquals(emptyMap<String, Map<Count, Int>>(), Storage.telemetryDaysFromJson("not json"))
        // What isn't a day, or a count this build knows, is left out.
        assertEquals(mapOf("2026-12-06" to mapOf(Count.WALLS to 2)),
            Storage.telemetryDaysFromJson("""{"2026-12-06":{"walls":2,"laterCount":9},"lastTry":5}"""))
    }

    @Test
    fun `what the switch says names its maker and what is never sent`() {
        assertTrue(Storage.TELEMETRY_NOTE.startsWith("I'm Robin, an indie dev building Moly."))
        assertTrue("Never which apps you use" in Storage.TELEMETRY_NOTE)
    }
}
