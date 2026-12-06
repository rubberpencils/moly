package xyz.robinroy.appblock

import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import xyz.robinroy.appblock.E2e.CLOCK
import xyz.robinroy.appblock.E2e.appears
import xyz.robinroy.appblock.E2e.ctx
import xyz.robinroy.appblock.E2e.device
import xyz.robinroy.appblock.E2e.eventually
import xyz.robinroy.appblock.E2e.freshState
import xyz.robinroy.appblock.E2e.min
import xyz.robinroy.appblock.E2e.openApp
import xyz.robinroy.appblock.E2e.openHome
import xyz.robinroy.appblock.E2e.scrollTo
import xyz.robinroy.appblock.E2e.seedUsage
import xyz.robinroy.appblock.E2e.setBlocker
import xyz.robinroy.appblock.E2e.shot
import xyz.robinroy.appblock.E2e.strictOn
import xyz.robinroy.appblock.E2e.text
import xyz.robinroy.appblock.E2e.textContains
import xyz.robinroy.appblock.E2e.waitFor
import xyz.robinroy.appblock.E2e.waitStill
import xyz.robinroy.appblock.Storage.Count
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.TimeZone

/**
 * The usage counts, end to end: counted only once the blocker has
 * started on the phone, the switch in the info sheet and what it
 * says before it goes off, what is counted, and a finished day going to
 * the server (the tests' own stand-in: a debug build sends nowhere).
 */
@RunWith(AndroidJUnit4::class)
class TelemetryE2eTest {

    // Cleanup is the outer rule, so a failure's screenshot is taken first.
    @get:org.junit.Rule(order = 0)
    val leave = E2e.Cleanup {
        Strict.resetForTests(ctx)
        Telemetry.resetForTests(ctx)
        device.findObject(text("Go to home screen"))?.click()
        device.pressHome()
    }

    @get:org.junit.Rule(order = 1)
    val screenshotOnFailure = E2e.ScreenshotOnFailure()

    private val dayMs = 24 * 60 * 60_000L
    private fun day(daysAgo: Int = 0) =
        Storage.dayOf(System.currentTimeMillis() - daysAgo * dayMs, TimeZone.getDefault())

    private fun kept() = Telemetry.keptForTests(ctx)
    private fun counted(what: Count) = kept()[day()]?.get(what) ?: 0

    private val fiveInTwoHours = xyz.robinroy.appblock.Rule(allowMin = 5, windowMin = 120)

    @Test
    fun usageCounts_startWhenTheBlockerFirstStarts_andGoOnWithItOffAgain() {
        // A phone where the blocker has never started: the fresh state has it running.
        freshState()
        setBlocker(false)
        Telemetry.resetForTests(ctx)
        openHome()

        // Moly has been opened, and nothing was counted: it isn't set up here yet.
        waitFor(text("Accessibility"))
        assertFalse(Telemetry.isSetUp(ctx))
        Telemetry.count(ctx, Count.WALLS)
        assertEquals(emptyMap<String, Map<Count, Int>>(), kept())

        // The sheet's yes isn't it either: the blocker is still off.
        waitFor(text("Accessibility")).click()
        waitFor(text("Agree and continue")).click()
        assertTrue("Accessibility settings didn't open", appears(By.pkg("com.android.settings")))
        assertFalse(Telemetry.isSetUp(ctx))

        // The blocker starts: switched on by the user there, or brought
        // back by Android after an update, with nothing tapped in Moly.
        setBlocker(true)
        assertTrue("the blocker started and Moly isn't set up", eventually { Telemetry.isSetUp(ctx) })

        // From here on a day is kept: opened once more, counted once.
        openHome()
        assertTrue("opening Moly wasn't counted", eventually { counted(Count.APP_OPENS) == 1 })
        assertEquals(setOf(day()), kept().keys)

        // And with the blocker off again it still is: that a phone's
        // blocker is off is what its maker needs to hear.
        setBlocker(false)
        assertTrue(Telemetry.isSetUp(ctx))
        assertFalse(Telemetry.about(ctx).accessibility)
        openHome()
        assertTrue("opening Moly with the blocker off wasn't counted", eventually { counted(Count.APP_OPENS) == 2 })
    }

    @Test
    fun theInfoSheetsSwitch_hearsFromTheMakerBeforeItGoesOff_andOffForgetsWhatWasCounted() {
        freshState()
        Telemetry.count(ctx, Count.WALLS)
        openHome()
        waitFor(By.desc("About")).click()
        val row = text("Share usage stats")
        scrollTo(row)
        waitFor(textContains("A few counts a day that help improve Moly."))
        fun chip() = device.findObject(row)?.parent?.parent?.findObject(By.text("On").clazz("android.widget.TextView"))
            ?.let { "On" } ?: device.findObject(row)?.parent?.parent?.findObject(By.text("Off"))?.let { "Off" }
        assertTrue("the switch isn't on to begin with", eventually { chip() == "On" })
        shot("telemetry-2-switch")

        // On: a tap doesn't switch it off, the maker speaks first.
        waitStill(row).click()
        waitFor(textContains("I'm Robin, an indie dev building Moly."))
        waitFor(textContains("Never which apps you use, what's on your screen or anything you type."))
        // And an address, for whoever would sooner write a mail.
        waitFor(textContains("hi@trymoly.com"))
        shot("telemetry-3-popup")

        // His name is a link to him.
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var opened: Intent? = null
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult {
                opened = intent
                return Instrumentation.ActivityResult(0, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            val link = waitStill(textContains("@_RobinRoy on X")).visibleBounds
            // The line is as wide as its words, and the link is all of it
            // after "Say hi:": a tap three quarters along lands on the name.
            assertTrue("the line is wider than its words: $link", link.width() < device.displayWidth * 2 / 3)
            device.click(link.left + link.width() * 3 / 4, link.centerY())
            val until = System.currentTimeMillis() + E2e.WAIT
            while (opened == null && System.currentTimeMillis() < until) Thread.sleep(100)
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        assertEquals("the tap didn't open a link", Intent.ACTION_VIEW, opened?.action)
        assertEquals(Uri.parse("https://x.com/_RobinRoy"), opened?.data)

        // Keep sharing: nothing changes.
        waitFor(text("Keep sharing")).click()
        assertTrue(device.wait(Until.gone(text("Keep sharing")), E2e.WAIT))
        assertTrue(Telemetry.shared(ctx))
        assertEquals(1, counted(Count.WALLS))

        // Turn off: off, said so on the row, and what was counted is gone.
        waitStill(row).click()
        waitFor(text("Turn off")).click()
        assertTrue(device.wait(Until.gone(text("Turn off")), E2e.WAIT))
        assertFalse(Telemetry.shared(ctx))
        assertTrue("the row doesn't say Off", eventually { chip() == "Off" })
        assertEquals(emptyMap<String, Map<Count, Int>>(), kept())
        Telemetry.count(ctx, Count.WALLS)
        assertEquals(emptyMap<String, Map<Count, Int>>(), kept())
        shot("telemetry-4-off")

        // Off: a tap turns it back on, no questions.
        waitStill(row).click()
        assertTrue("the row doesn't say On again", eventually { chip() == "On" })
        assertTrue(Telemetry.shared(ctx))
        assertFalse(appears(text("Keep sharing"), 1_000))
    }

    @Test
    fun aWall_isCountedWhenItComesUp_once_andNeverByItsAppsName() {
        freshState(mapOf(CLOCK to xyz.robinroy.appblock.Rule(allowMin = 1, windowMin = 120)))
        seedUsage(CLOCK, startAgo = 11.min, endAgo = 10.min, windowMin = 120)

        openApp(CLOCK)
        waitFor(textContains("Clock is blocked"))
        assertTrue("the wall wasn't counted", eventually { counted(Count.WALLS) == 1 })
        // It stays up, looked at again every few seconds: still the one wall.
        assertFalse("the wall was counted again while it stayed", eventually(4_000) { counted(Count.WALLS) > 1 })
        assertEquals(0, counted(Count.FEED_WALLS))
        assertFalse(Storage.telemetryDaysToJson(kept()).contains("deskclock"))
    }

    @Test
    fun strictMode_startedAndEndedByACode_isCounted() {
        freshState()
        strictOn(Storage.WayOut.COOLDOWN, cooldownMin = 60)
        assertTrue(eventually { counted(Count.STRICT_STARTED) == 1 })

        assertEquals(Storage.UnlockOutcome.UNLOCKED,
            Strict.tryUnlock(ctx, Storage.loadStrict(ctx).unlockCode).outcome)
        assertEquals(1, counted(Count.STRICT_ENDED_CODE))
        assertEquals(0, counted(Count.STRICT_ENDED_COOLDOWN))
        assertEquals(0, counted(Count.STRICT_ENDED_OTHER))
    }

    @Test
    fun finishedDays_goOutWhenMolyOpens_oldestFirst_andAreForgottenOnceTaken() {
        freshState(mapOf(CLOCK to fiveInTwoHours))
        Telemetry.seedForTests(ctx, mapOf(
            day(2) to mapOf(Count.WALLS to 2, Count.APP_OPENS to 1),
            day(1) to mapOf(Count.FEED_WALLS to 1)))
        val posted = mutableListOf<JSONObject>()
        Telemetry.post = { body -> synchronized(posted) { posted += JSONObject(body) }; 201 }

        openHome()
        assertTrue("the finished days weren't sent", eventually { synchronized(posted) { posted.size } == 2 })
        assertTrue(eventually { !Telemetry.sendingForTests() })
        val (first, second) = synchronized(posted) { posted.toList() }

        // Two days ago first, with what was counted then and what Moly is like now.
        assertEquals(day(2), first.getString("day"))
        assertEquals(2, first.getInt("walls"))
        assertEquals(1, first.getInt("appOpens"))
        assertEquals(0, first.getInt("feedWalls"))
        assertEquals(Storage.senderId(ctx), first.getString("senderId"))
        assertEquals(1, first.getInt("limitedApps"))
        assertEquals("off", first.getString("strict"))
        assertEquals(true, first.getBoolean("accessibility"))
        assertEquals("other", first.getString("installSource"))
        assertEquals(android.os.Build.VERSION.SDK_INT, first.getInt("androidSdk"))
        assertTrue(first.getString("installDay"), Regex("\\d{4}-\\d{2}-\\d{2}").matches(first.getString("installDay")))
        // The app that is limited is counted, never named.
        assertFalse(first.toString(), first.toString().contains(CLOCK))

        assertEquals(day(1), second.getString("day"))
        assertEquals(1, second.getInt("feedWalls"))
        assertEquals(0, second.getInt("walls"))

        // Taken: forgotten. Today isn't over, so it stays, and isn't sent.
        assertEquals(setOf(day()), kept().keys)
        assertFalse(synchronized(posted) { posted.any { it.getString("day") == day() } })
    }

    @Test
    fun aDayTheServerRefuses_isDropped_andOneThatDidntGetThrough_waits() {
        freshState()
        Telemetry.seedForTests(ctx, mapOf(
            day(3) to mapOf(Count.WALLS to 9),
            day(2) to mapOf(Count.WALLS to 2),
            day(1) to mapOf(Count.WALLS to 1)))
        val asked = mutableListOf<String>()
        // The oldest is refused for good; the next finds the server down.
        Telemetry.post = { body ->
            val day = JSONObject(body).getString("day")
            synchronized(asked) { asked += day }
            if (day == day(3)) 400 else 503
        }

        openHome()
        assertTrue(eventually { synchronized(asked) { asked.size } == 2 })
        assertTrue(eventually { !Telemetry.sendingForTests() })
        // After the day that didn't get through, the one behind it wasn't tried.
        assertEquals(listOf(day(3), day(2)), synchronized(asked) { asked.toList() })
        assertEquals(setOf(day(2), day(1), day()), kept().keys)
        assertEquals(2, kept().getValue(day(2))[Count.WALLS])

        // And it isn't tried again straight away: opening Moly a second time sends nothing.
        openHome()
        assertFalse(eventually(2_000) { synchronized(asked) { asked.size } > 2 })
    }

    @Test
    fun withTheSwitchOff_nothingIsSent() {
        freshState()
        Telemetry.seedForTests(ctx, mapOf(day(1) to mapOf(Count.WALLS to 1)))
        Telemetry.setShared(ctx, false)
        var asked = 0
        Telemetry.post = { _ -> asked++; 201 }

        openHome()
        waitFor(text("Block an app"))
        assertFalse(eventually(2_000) { asked > 0 })
        assertEquals(emptyMap<String, Map<Count, Int>>(), kept())
    }
}
