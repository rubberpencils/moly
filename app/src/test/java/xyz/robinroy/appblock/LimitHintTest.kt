package xyz.robinroy.appblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.robinroy.appblock.Storage.Recent
import xyz.robinroy.appblock.Storage.Session
import java.time.LocalDate
import java.time.ZoneId

/**
 * The limit sheet's hints: what a limit comes to in a day, an app's last
 * two weeks replayed under it, and the quick pick suggested from them.
 * Times are minutes after midnight of a fixed first day, in UTC.
 */
class LimitHintTest {

    private val zone = ZoneId.of("UTC")
    private val day0 = LocalDate.of(2026, 3, 2)
    private val t0 = Storage.dayBounds(day0, zone).first
    private val Int.min get() = this * 60_000L
    private val app = "com.instagram.android"

    /** A visit on day `day` (0 is `day0`) from `h`:`m` for `minutes`. */
    private fun visit(day: Int, h: Int, m: Int, minutes: Int): Pair<Long, Long> {
        val start = t0 + day * 1440.min + (h * 60 + m).min
        return start to start + minutes.min
    }

    /** `days` days, each with the same visits: (hour, minute, length in minutes). */
    private fun everyDay(days: Int, vararg visits: Triple<Int, Int, Int>) =
        Recent((0 until days).flatMap { d -> visits.map { (h, m, len) -> visit(d, h, m, len) } }, days)

    private fun total(spans: List<Pair<Long, Long>>) = spans.sumOf { it.second - it.first }

    // ---- the most a rule gives in a day ----

    @Test
    fun `daily cap - every allowance used as it comes back`() {
        assertEquals(60L, Storage.dailyCapMin(Rule(5, 120)))
        assertEquals(240L, Storage.dailyCapMin(Rule(10, 60)))
        assertEquals(180L, Storage.dailyCapMin(Rule(30, 240)))
        assertEquals(60L, Storage.dailyCapMin(Rule(60, 1440)))
        // 14 whole windows of 100 minutes in a day, and 40 minutes of a 15th: room for its 7 too.
        assertEquals(105L, Storage.dailyCapMin(Rule(7, 100)))
    }

    @Test
    fun `daily cap - a window longer than a day spreads its allowance`() {
        assertEquals(51L, Storage.dailyCapMin(Rule(360, 10_080)))   // 6 hours in any week
        assertEquals(30L, Storage.dailyCapMin(Rule(60, 2880)))
        assertEquals(0L, Storage.dailyCapMin(Rule(1, 10_080)))
    }

    @Test
    fun `daily cap in words`() {
        assertEquals("up to 1 hour a day", Storage.dailyCapPhrase(Rule(5, 120)))
        assertEquals("up to 4 hours a day", Storage.dailyCapPhrase(Rule(10, 60)))
        assertEquals("about 51 minutes a day", Storage.dailyCapPhrase(Rule(360, 10_080)))
        assertEquals("less than a minute a day", Storage.dailyCapPhrase(Rule(1, 10_080)))
    }

    @Test
    fun `the picker's note says what a new block comes to in a day`() {
        assertEquals("New blocks start at 5 minutes in any 2 hours, up to 1 hour a day. Change it after.",
            Storage.newBlockNote(Rule(5, 120)))
    }

    // ---- past use, replayed under a rule ----

    @Test
    fun `replay - use under the allowance is untouched`() {
        val spans = listOf(visit(0, 9, 0, 2), visit(0, 9, 30, 2), visit(0, 14, 0, 4))
        assertEquals(spans, Storage.replay(spans, Rule(5, 120)))
    }

    @Test
    fun `replay - a long visit ends at the wall`() {
        val spans = listOf(visit(0, 9, 0, 45))
        assertEquals(listOf(visit(0, 9, 0, 5)), Storage.replay(spans, Rule(5, 120)))
    }

    @Test
    fun `replay - a visit while blocked is lost, whole`() {
        val spans = listOf(visit(0, 9, 0, 5), visit(0, 9, 30, 10), visit(0, 10, 59, 3))
        assertEquals(listOf(visit(0, 9, 0, 5)), Storage.replay(spans, Rule(5, 120)))
    }

    @Test
    fun `replay - a visit gets what's left of the allowance`() {
        // 3 of the 5 minutes went at 9:00; at 10:40 there are 2 left, and nothing comes back before 11:00.
        val spans = listOf(visit(0, 9, 0, 3), visit(0, 10, 40, 10))
        assertEquals(listOf(visit(0, 9, 0, 3), visit(0, 10, 40, 2)), Storage.replay(spans, Rule(5, 120)))
    }

    @Test
    fun `replay - time comes back while the app is open`() {
        // At 11:01, 4 of 9:00's 5 minutes are still in the window: 1 minute left. But those 4
        // leave the window a minute at a time as this visit goes on, so it runs a full 5.
        val spans = listOf(visit(0, 9, 0, 5), visit(0, 11, 1, 30))
        assertEquals(listOf(visit(0, 9, 0, 5), visit(0, 11, 1, 5)), Storage.replay(spans, Rule(5, 120)))
    }

    @Test
    fun `replay - once the window has passed, the whole allowance is back`() {
        val spans = listOf(visit(0, 9, 0, 5), visit(0, 11, 5, 30), visit(1, 9, 0, 1))
        assertEquals(listOf(visit(0, 9, 0, 5), visit(0, 11, 5, 5), visit(1, 9, 0, 1)),
            Storage.replay(spans, Rule(5, 120)))
    }

    @Test
    fun `replay - a day's allowance carries over midnight`() {
        // 60 minutes in any day: yesterday evening's hour is still in the window this morning.
        val spans = listOf(visit(0, 21, 0, 60), visit(1, 8, 0, 20), visit(1, 21, 30, 20))
        assertEquals(listOf(visit(0, 21, 0, 60), visit(1, 21, 30, 20)), Storage.replay(spans, Rule(60, 1440)))
    }

    /** The slow, obvious way: a second at a time, asking the blocker's own sum whether the allowance is gone. */
    private fun replaySlowly(spans: List<Pair<Long, Long>>, rule: Rule): List<Pair<Long, Long>> {
        val kept = ArrayList<Pair<Long, Long>>()
        val allowMs = rule.allowMin * 60_000L
        for ((start, end) in spans) {
            var t = start
            while (t < end && Storage.usedMs(kept + (start to t), rule.windowMin, t) < allowMs) t += 1000
            if (t > start) kept += start to t
        }
        return kept
    }

    @Test
    fun `replay - agrees with the blocker's own sum, a second at a time`() {
        val rules = listOf(Rule(5, 120), Rule(10, 60), Rule(15, 120), Rule(30, 240), Rule(60, 1440), Rule(7, 33), Rule(1, 2))
        for (seed in 1L..6L) {
            val rnd = java.util.Random(seed)
            // Three days of visits, whole seconds: bursts of short ones and the odd long one.
            val spans = ArrayList<Pair<Long, Long>>()
            var t = t0
            while (t < t0 + 3 * 1440.min) {
                t += (if (rnd.nextInt(3) == 0) rnd.nextInt(4 * 3600) else rnd.nextInt(600)) * 1000L
                val len = (if (rnd.nextInt(5) == 0) rnd.nextInt(3600) else rnd.nextInt(240)) * 1000L + 1000
                spans += t to t + len
                t += len
            }
            for (rule in rules) {
                assertEquals("seed $seed, $rule", replaySlowly(spans, rule), Storage.replay(spans, rule))
            }
        }
    }

    // ---- the history, as the hints want it ----

    @Test
    fun `recent - the last 14 days, up to now`() {
        val today = day0.plusDays(20)
        val now = Storage.dayBounds(today, zone).first + 600.min   // 10:00 today
        val sessions = listOf(
            Session(app, visit(6, 12, 0, 30).first, visit(6, 12, 0, 30).second),     // 14 days back: outside
            Session(app, visit(7, 12, 0, 30).first, visit(7, 12, 0, 30).second),     // 13 days back: inside
            Session(app, visit(20, 9, 30, 60).first, visit(20, 9, 30, 60).second))   // going on now
        val recent = Storage.recent(sessions, day0, today, zone, now)!!
        assertEquals(14, recent.days)
        assertEquals(listOf(visit(7, 12, 0, 30), visit(20, 9, 30, 30)), recent.spans)
        assertEquals(60.min / 14, recent.avgMs)
    }

    @Test
    fun `recent - a younger history counts only its own days`() {
        val today = day0.plusDays(2)
        val now = Storage.dayBounds(today, zone).second
        val sessions = listOf(Session(app, visit(0, 12, 0, 30).first, visit(0, 12, 0, 30).second))
        val recent = Storage.recent(sessions, day0, today, zone, now)!!
        assertEquals(3, recent.days)
        assertEquals(10.min, recent.avgMs)
    }

    @Test
    fun `recent - no history, nothing to go by`() {
        assertNull(Storage.recent(emptyList(), null, day0, zone, t0))
    }

    // ---- the hint under the summary ----

    @Test
    fun `hint - without history, the most the limit can give`() {
        assertEquals("Up to 1 hour a day, if you use every minute as it comes back.",
            Storage.limitHint(Rule(5, 120), null))
        assertEquals("Up to 4 hours a day, if you use every minute as it comes back.",
            Storage.limitHint(Rule(10, 60), null))
        assertEquals("About 51 minutes a day, on average.", Storage.limitHint(Rule(360, 10_080), null))
        assertEquals("Less than a minute a day, on average.", Storage.limitHint(Rule(1, 10_080), null))
    }

    @Test
    fun `hint - an app hardly used says no more than that`() {
        val recent = everyDay(14, Triple(9, 0, 0)).copy(spans = listOf(visit(3, 9, 0, 5)))   // 5 minutes in 14 days
        assertEquals("Up to 1 hour a day, if you use every minute as it comes back.",
            Storage.limitHint(Rule(5, 120), recent))
    }

    @Test
    fun `hint - the last two weeks under this limit, beside what the app gets now`() {
        // An hour and a half a day, in three sittings.
        val recent = everyDay(14, Triple(8, 0, 30), Triple(13, 0, 30), Triple(21, 0, 30))
        assertEquals("About 15 minutes a day, going by your last 14 days. You average 1 hour 30 minutes now.",
            Storage.limitHint(Rule(5, 120), recent))
        assertEquals("About 45 minutes a day, going by your last 14 days. You average 1 hour 30 minutes now.",
            Storage.limitHint(Rule(15, 120), recent))
    }

    @Test
    fun `hint - a limit above how the app is used says so`() {
        val recent = everyDay(14, Triple(8, 0, 30), Triple(13, 0, 30), Triple(21, 0, 30))
        assertEquals("About what you use now: 1 hour 30 minutes a day, going by your last 14 days.",
            Storage.limitHint(Rule(30, 240), recent))
    }

    @Test
    fun `hint - a limit that leaves next to nothing`() {
        // 20 minutes on one day in ten: 2 minutes a day. A minute in any week lets through 2 in all.
        val recent = Recent(listOf(visit(1, 9, 0, 20)), 10)
        assertEquals("Less than a minute a day, going by your last 10 days. You average 2 minutes now.",
            Storage.limitHint(Rule(1, 10_080), recent))
    }

    @Test
    fun `hint - a history one day old goes by today`() {
        val recent = everyDay(1, Triple(8, 0, 30), Triple(13, 0, 30))
        assertEquals("About 10 minutes a day, going by today. You average 1 hour now.",
            Storage.limitHint(Rule(5, 120), recent))
    }

    // ---- the suggested quick pick ----

    @Test
    fun `suggestion - the quick pick that leaves about half`() {
        // Two hours a day in four sittings: 15 in any 2 hours leaves an hour (as does an hour
        // in any day, further down the list).
        val heavy = everyDay(14, Triple(8, 0, 30), Triple(12, 30, 30), Triple(17, 0, 30), Triple(21, 30, 30))
        assertEquals(Rule(15, 120), Storage.suggestRule(heavy))
        // Twenty minutes in one go: 10 in any hour leaves ten.
        val light = everyDay(14, Triple(21, 0, 20))
        assertEquals(Rule(10, 60), Storage.suggestRule(light))
    }

    @Test
    fun `suggestion - none without enough use to go by`() {
        assertNull(Storage.suggestRule(null))
        assertNull(Storage.suggestRule(everyDay(14, Triple(21, 0, 9))))
        assertNull(Storage.suggestRule(Recent(emptyList(), 14)))
    }

    @Test
    fun `quick pick labels`() {
        assertEquals("5 minutes in 2 hours", Storage.pickLabel(Rule(5, 120), suggested = false))
        assertEquals("Suggested: 15 minutes in 2 hours", Storage.pickLabel(Rule(15, 120), suggested = true))
    }
}
