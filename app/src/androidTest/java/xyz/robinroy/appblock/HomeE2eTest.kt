package xyz.robinroy.appblock

import android.widget.EditText
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import xyz.robinroy.appblock.E2e.CLOCK
import xyz.robinroy.appblock.E2e.appears
import xyz.robinroy.appblock.E2e.ctx
import xyz.robinroy.appblock.E2e.device
import xyz.robinroy.appblock.E2e.freshState
import xyz.robinroy.appblock.E2e.limitFields
import xyz.robinroy.appblock.E2e.min
import xyz.robinroy.appblock.E2e.openApp
import xyz.robinroy.appblock.E2e.openHome
import xyz.robinroy.appblock.E2e.pressOk
import xyz.robinroy.appblock.E2e.seedUsage
import xyz.robinroy.appblock.E2e.setBlocker
import xyz.robinroy.appblock.E2e.shell
import xyz.robinroy.appblock.E2e.shot
import xyz.robinroy.appblock.E2e.text
import xyz.robinroy.appblock.E2e.textContains
import xyz.robinroy.appblock.E2e.waitFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/**
 * The home screen and the limit dialog: what you set there is what gets
 * saved and what the blocker enforces, and what the dialog says a limit
 * comes to in a day.
 */
@RunWith(AndroidJUnit4::class)
class HomeE2eTest {

    // Cleanup is the outer rule, so a failure's screenshot is taken first.
    @get:Rule(order = 0)
    val leave = E2e.Cleanup {
        device.findObject(text("Go to home screen"))?.click()
        // A test failing mid-way must not leave the blocker off for the next one.
        setBlocker(true)
        device.pressHome()
    }

    @get:Rule(order = 1)
    val screenshotOnFailure = E2e.ScreenshotOnFailure()

    private fun openLimitDialog(label: String) {
        waitFor(By.desc("Set limit for $label")).click()
        waitFor(text("Set limit"))
    }

    @Test
    fun typedLimit_isSaved_homeShowsIt_andTheBlockerEnforcesIt() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        openHome()
        openLimitDialog("Clock")

        // Allow is in minutes, "in any" opens in hours (120 min = 2 hrs).
        val (allow, window) = limitFields()
        allow.text = "10"
        window.text = "1"
        pressOk()

        waitFor(text("10 minutes in any 1 hour · 0 seconds used"))
        assertEquals(Rule(10, 60), Storage.loadRules(ctx)[CLOCK])

        // 10 min used 20-30 min ago: spent under the new rule (under the old
        // 5-in-2-hrs it would be spent too, so check the wait reflects 1 hr).
        seedUsage(CLOCK, startAgo = 30.min, endAgo = 20.min, windowMin = 60)
        openApp(CLOCK)
        val message = waitFor(textContains("Clock is blocked")).text
        assertTrue(message, Regex("(?s).*Try again in (30|31) minutes\\..*").matches(message))
    }

    @Test
    fun steppersAndUnits_changeTheLimit() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        openHome()
        openLimitDialog("Clock")

        waitFor(By.desc("Allow: more")).click()      // 5 -> 6 min
        waitFor(By.desc("In any: less")).click()     // 2 -> 1 hr
        waitFor(text("6 minutes in any 1 hour"))           // the live summary follows
        pressOk()

        waitFor(text("6 minutes in any 1 hour · 0 seconds used"))
        assertEquals(Rule(6, 60), Storage.loadRules(ctx)[CLOCK])

        // Switching the window's unit keeps the number: 1 hr -> 1 day.
        openLimitDialog("Clock")
        waitFor(text("days")).click()
        pressOk()

        waitFor(text("6 minutes in any 1 day · 0 seconds used"))
        assertEquals(Rule(6, 1440), Storage.loadRules(ctx)[CLOCK])
    }

    @Test
    fun quickPick_fillsBothSides() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        openHome()
        openLimitDialog("Clock")

        // The picks scroll sideways; in full words this one starts out of view.
        waitFor(text("5 minutes in 2 hours"))
        val pick = device.findObject(By.clazz(android.widget.HorizontalScrollView::class.java))
            .scrollUntil(androidx.test.uiautomator.Direction.RIGHT, Until.findObject(text("30 minutes in 4 hours")))
        assertTrue("the 30-in-4 quick pick isn't there", pick != null)
        pick.click()
        pressOk()

        waitFor(text("30 minutes in any 4 hours · 0 seconds used"))
        assertEquals(Rule(30, 240), Storage.loadRules(ctx)[CLOCK])
    }

    @Test
    fun limitDialog_saysWhatTheLimitComesToInADay() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        openHome()
        openLimitDialog("Clock")

        // Nothing known of how Clock is used: the most the limit can give, and it follows the fields.
        waitFor(text("Up to 1 hour a day, if you use every minute as it comes back."))
        shot("limit-1-hint-without-history")
        waitFor(By.desc("In any: less")).click()     // 2 -> 1 hr
        waitFor(text("Up to 2 hours a day, if you use every minute as it comes back."))
        // No history, no suggestion: the quick picks are as they were.
        waitFor(text("5 minutes in 2 hours"))
        assertFalse(appears(textContains("Suggested"), timeout = 1_000))
    }

    @Test
    fun limitDialog_goesByTheAppsLastTwoWeeks_andSuggestsWhereToStart() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        // Clock for half an hour at 8 AM, 1 PM and 9 PM, an hour and a half a day, on each of
        // the 13 days before today: with today, the two weeks the dialog reads. Past days at
        // fixed hours, so the time of day the test runs at doesn't change what it sees.
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        History.insertForTests(ctx, (1L..13L).flatMap { ago ->
            listOf(8, 13, 21).map { hour ->
                val start = today.minusDays(ago).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
                Storage.Session(CLOCK, start, start + 30.min)
            }
        })
        openHome()
        openLimitDialog("Clock")

        // 5 minutes of each sitting would have got through: 15 minutes on 13 days of 14.
        waitFor(text("About 13 minutes a day, going by your last 14 days. You average 1 hour 23 minutes now."))
        // The quick pick that would have left about half of it is named, and comes first.
        val suggested = waitFor(text("Suggested: 15 minutes in 2 hours"))
        assertTrue("the suggested quick pick isn't first",
            suggested.visibleBounds.left < waitFor(text("5 minutes in 2 hours")).visibleBounds.left)
        shot("limit-2-hint-from-history")

        suggested.click()
        waitFor(text("15 minutes in any 2 hours"))
        waitFor(text("About 41 minutes a day, going by your last 14 days. You average 1 hour 23 minutes now."))
        shot("limit-3-suggestion-picked")
        pressOk()

        waitFor(text("15 minutes in any 2 hours · 0 seconds used"))
        assertEquals(Rule(15, 120), Storage.loadRules(ctx)[CLOCK])
        shot("limit-4-saved")
    }

    @Test
    fun allowanceAsLongAsTheWindow_isRefused_untilItFits() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        openHome()
        openLimitDialog("Clock")

        val (allow, window) = limitFields()
        window.text = "1"          // 1 hr
        allow.text = "60"         // as long as the window: would never block
        assertFalse(waitFor(text("OK")).isEnabled)
        waitFor(textContains("shorter than the window"))

        allow.text = "59"
        assertTrue(device.wait(Until.hasObject(text("OK").enabled(true)), E2e.WAIT))
        pressOk()

        waitFor(text("59 minutes in any 1 hour · 0 seconds used"))
        assertEquals(Rule(59, 60), Storage.loadRules(ctx)[CLOCK])
    }

    @Test
    fun cancel_changesNothing() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        openHome()
        openLimitDialog("Clock")

        limitFields()[0].text = "20"
        waitFor(text("Cancel")).click()

        waitFor(text("5 minutes in any 2 hours · 0 seconds used"))
        assertEquals(Rule(5, 120), Storage.loadRules(ctx)[CLOCK])
    }

    @Test
    fun remove_asksFirst_thenTheAppIsGone() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        openHome()
        openLimitDialog("Clock")

        waitFor(text("Remove")).click()
        waitFor(text("Remove Clock?"))
        waitFor(text("Yes")).click()

        waitFor(textContains("No apps blocked yet"))
        assertTrue(Storage.loadRules(ctx).isEmpty())
    }

    @Test
    fun pickingAnApp_addsItWithTheDefaultLimit() {
        freshState()
        openHome()

        waitFor(text("Block an app")).click()
        // What a new block starts at, and what that is in a day.
        waitFor(text("New blocks start at 5 minutes in any 2 hours, up to 1 hour a day. Change it after."))
        shot("limit-5-picker-note")
        waitFor(By.clazz(EditText::class.java)).text = "Clock"   // the search box
        waitFor(text("Clock").clazz(TextView::class.java)).click()   // the row, not the search box
        waitFor(text("Block 1 selected app")).click()

        waitFor(text("5 minutes in any 2 hours · 0 seconds used"))
        assertEquals(Rule(5, 120), Storage.loadRules(ctx)[CLOCK])
    }

    @Test
    fun losingAccessibility_pausesBlocking_andKeepsTheRules() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        setBlocker(false)
        openHome()

        waitFor(textContains("Blocking is paused"))
        assertFalse(appears(By.desc("Set limit for Clock"), timeout = 1_000))

        setBlocker(true)
        openHome()

        waitFor(text("5 minutes in any 2 hours · 0 seconds used"))
        assertEquals(Rule(5, 120), Storage.loadRules(ctx)[CLOCK])
    }

    @Test
    fun turningOnAccessibility_explainsWhatItSees_thenOpensItsSettings() {
        freshState()
        setBlocker(false)
        openHome()

        waitFor(text("Accessibility")).click()
        waitFor(text("Turn on Moly in Accessibility"))
        waitFor(textContains("never reads what's on screen"))

        // Not now: the sheet closes and Moly is still what's on screen.
        waitFor(text("Not now")).click()
        assertTrue("the sheet didn't close",
            device.wait(Until.gone(text("Turn on Moly in Accessibility")), E2e.WAIT))
        waitFor(text("Accessibility"))
        assertEquals("Not now left Moly", ctx.packageName, device.currentPackageName)

        // Asked again, and agreed to: on to the system's settings.
        waitFor(text("Accessibility")).click()
        waitFor(text("Agree and continue")).click()

        assertTrue("Accessibility settings didn't open",
            appears(By.pkg("com.android.settings"), timeout = E2e.WAIT))
    }

    @Test
    fun home_saysTheTimeUsedExactly_inFullWords() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        seedUsage(CLOCK, startAgo = 30.min, endAgo = 30.min - 125_400, windowMin = 120)   // 2:05.4
        openHome()
        // To the second, cut rather than rounded up to "3 min".
        waitFor(text("5 minutes in any 2 hours · 2 minutes 5 seconds used"))
    }

    @Test
    fun withoutUsageAccess_homeShowsTimeLeftInsteadOfScreenTime() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        seedUsage(CLOCK, startAgo = 30.min, endAgo = 28.min, windowMin = 120)
        shell("appops set ${ctx.packageName} GET_USAGE_STATS deny")   // freshState grants it back
        openHome()

        // Optional: blocking stays on, the row just can't show today's screen time.
        waitFor(text("3 minutes left"))
        assertFalse(appears(textContains("Blocking is paused"), timeout = 1_000))
    }
}
