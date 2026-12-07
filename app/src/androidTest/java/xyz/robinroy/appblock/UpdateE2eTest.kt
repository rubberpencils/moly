package xyz.robinroy.appblock

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.widget.EditText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import xyz.robinroy.appblock.E2e.CLOCK
import xyz.robinroy.appblock.E2e.ctx
import xyz.robinroy.appblock.E2e.device
import xyz.robinroy.appblock.E2e.eventually
import xyz.robinroy.appblock.E2e.freshState
import xyz.robinroy.appblock.E2e.min
import xyz.robinroy.appblock.E2e.openApp
import xyz.robinroy.appblock.E2e.openHome
import xyz.robinroy.appblock.E2e.scrollTo
import xyz.robinroy.appblock.E2e.seedUsage
import xyz.robinroy.appblock.E2e.shot
import xyz.robinroy.appblock.E2e.text
import xyz.robinroy.appblock.E2e.textContains
import xyz.robinroy.appblock.E2e.waitFor
import xyz.robinroy.appblock.E2e.wallText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A build the server calls too old, end to end: the home screen that
 * shows only the way to the update, the Update button's two ends (Play's
 * own screen, or Moly's page in the Play Store), the wall that goes on
 * blocking and says so too, and the server's answer kept and corrected.
 * The widget's side is in WidgetE2eTest, the real server's in
 * FullStackE2eTest. Play itself is stood in for: its update screen only
 * exists for a copy of Moly that Play installed.
 */
@RunWith(AndroidJUnit4::class)
class UpdateE2eTest {

    // Cleanup is the outer rule, so a failure's screenshot is taken first.
    @get:org.junit.Rule(order = 0)
    val leave = E2e.Cleanup {
        Update.resetForTests(ctx)
        device.findObject(text("Go to home screen"))?.click()
        device.pressBack(); device.pressBack()
        device.pressHome()
    }

    @get:org.junit.Rule(order = 1)
    val screenshotOnFailure = E2e.ScreenshotOnFailure()

    /** A version no build has: every build is older. And one every build is newer than. */
    private val newerThanAny = "99.0.0"
    private val olderThanAny = "0.0.1"

    private val oneInTwoHours = xyz.robinroy.appblock.Rule(allowMin = 1, windowMin = 120)
    private val card = textContains("Update it to go on using it.")

    /** Moly opened as from the launcher. (E2e.openHome waits for "Block an app", which a build too old doesn't show.) */
    private fun openMoly() {
        ctx.startActivity(Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    /** Google Play, for the Update button: with an update to give, or without. */
    private class FakePlay(private val hasUpdate: Boolean) : Update.Play {
        @Volatile var asked = 0
        override fun start(activity: Activity, otherwise: () -> Unit) {
            asked++
            if (!hasUpdate) otherwise()
        }
    }

    @Test
    fun aBuildTooOld_showsOnlyTheWayToTheUpdate_withStrictModeAndHelpStillInReach() {
        freshState(mapOf(CLOCK to oneInTwoHours))
        openHome()
        waitFor(text("Clock"))
        assertNull(device.findObject(card))

        // The server's oldest allowed version passes this build while Moly is open: the screen follows.
        Update.rememberForTests(ctx, newerThanAny)
        waitFor(text("Update Moly"))
        waitFor(card)
        waitFor(textContains("This version of Moly is out of date."))
        waitFor(text("Update"))
        // The list and the way to add to it are gone, and it says where they went.
        assertTrue(device.wait(Until.gone(text("Block an app")), E2e.WAIT))
        assertNull(device.findObject(text("Clock")))
        assertNull(device.findObject(text("Blocked apps")))
        waitFor(textContains("Your 1 blocked app is saved and still blocked. The list is back once Moly is updated."))
        shot("update-1-home")

        // Strict mode's page is still a tap away (its way out mustn't be shut in)...
        waitFor(By.desc("Strict mode is off")).click()
        waitFor(text("Choose your way out."))
        device.pressBack()
        waitFor(card)
        // ...and so is writing to us.
        waitFor(By.desc("About")).click()
        scrollTo(text("Help & feedback")).click()
        waitFor(By.clazz(EditText::class.java))
        device.pressBack(); device.pressBack(); device.pressBack()

        // Opened again, it's the same: the screen is drawn from what was kept.
        openMoly()
        waitFor(card)
        assertNull(device.findObject(text("Block an app")))

        // The build is allowed again (an update does this by being newer): all back, nothing asked.
        Update.rememberForTests(ctx, olderThanAny)
        waitFor(text("Block an app"))
        waitFor(text("Clock"))
        assertNull(device.findObject(card))
    }

    @Test
    fun tooOld_withARequiredSettingOff_saysBoth() {
        // The update card mustn't hide that Moly isn't blocking.
        freshState(mapOf(CLOCK to oneInTwoHours))
        E2e.setBlocker(false)
        Update.rememberForTests(ctx, newerThanAny)
        openMoly()
        waitFor(card)
        waitFor(text("Finish setup"))
        waitFor(textContains("Your 1 blocked app is saved. The list is back once Moly is updated."))
    }

    @Test
    fun theUpdateButton_opensPlaysUpdateScreen_orMolysPageInThePlayStore() {
        freshState()
        openHome()
        Update.rememberForTests(ctx, newerThanAny)

        // Play has the update: its screen is asked for, once, and nothing else is opened.
        val withUpdate = FakePlay(hasUpdate = true)
        Update.play = withUpdate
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
            waitFor(text("Update")).click()
            assertTrue("Play wasn't asked for its update screen", eventually { withUpdate.asked == 1 })
            assertNull("something else was opened: $opened", opened)
            // Left without updating (Play's screen closed): the card is still there.
            waitFor(card)

            // Play has none to give, or couldn't say: Moly's page in the Play Store.
            val without = FakePlay(hasUpdate = false)
            Update.play = without
            waitFor(text("Update")).click()
            assertTrue("Play wasn't asked", eventually { without.asked == 1 })
            assertTrue("nothing was opened", eventually { opened != null })
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        assertEquals(Intent.ACTION_VIEW, opened?.action)
        assertEquals(Uri.parse("market://details?id=${ctx.packageName}"), opened?.data)
        assertEquals("com.android.vending", opened?.`package`)
        waitFor(card)
    }

    @Test
    fun theWall_goesOnBlocking_andAsksForTheUpdateToo() {
        freshState(mapOf(CLOCK to oneInTwoHours))
        seedUsage(CLOCK, startAgo = 11.min, endAgo = 10.min, windowMin = 120)
        openApp(CLOCK)
        assertTrue("no wall over Clock", eventually { wallText(CLOCK) != null })
        assertFalse("a build that's allowed asks for an update on its wall: ${wallText(CLOCK)}",
            wallText(CLOCK)!!.any { it == Storage.UPDATE_NOTE || it == Storage.UPDATE_TITLE })

        // Too old, learnt with the wall already up: it's built again with the line and the button.
        Update.rememberForTests(ctx, newerThanAny)
        assertTrue("the wall doesn't ask for the update: ${wallText(CLOCK)}",
            eventually { wallText(CLOCK)?.contains(Storage.UPDATE_NOTE) == true })
        val wall = wallText(CLOCK)!!
        // Everything it said before, it still says.
        assertTrue(wall.toString(), wall.any { it.startsWith("Clock is blocked.") && "Try again in" in it })
        assertTrue(wall.toString(), "Go to home screen" in wall)
        assertEquals(listOf(Storage.UPDATE_NOTE, Storage.UPDATE_TITLE), wall.takeLast(2))
        waitFor(textContains("This version of Moly is out of date."))
        shot("update-2-wall")

        // Its button goes to Moly, where the update is.
        waitFor(text("Update Moly")).click()
        waitFor(card)
        assertEquals(ctx.packageName, device.currentPackageName)

        // Clock is as blocked as it was.
        openApp(CLOCK)
        assertTrue("Clock isn't walled any more", eventually { wallText(CLOCK)?.contains(Storage.UPDATE_NOTE) == true })

        // Allowed again: the wall is the plain one.
        Update.rememberForTests(ctx, olderThanAny)
        assertTrue("the wall still asks: ${wallText(CLOCK)}", eventually {
            wallText(CLOCK)?.let { texts -> Storage.UPDATE_NOTE !in texts && texts.any { it.startsWith("Clock is blocked.") } } == true
        })
    }

    @Test
    fun theServersAnswer_isKept_andOneSetTooHighIsGoneTheNextTimeMolyOpens() {
        freshState()
        // A debug build has nobody to ask: no test or development build reaches trymoly.com.
        assertNull(Update.fetch)

        var answer: String? = """{"minVersion":"$newerThanAny"}"""
        var asked = 0
        Update.fetch = { asked++; answer }

        // Moly opened: it asks, keeps the answer, and the screen follows it.
        openMoly()
        waitFor(card)
        assertEquals(newerThanAny, Update.rememberedForTests(ctx))
        assertEquals(1, asked)

        // Opened again straight away, it doesn't ask again.
        openMoly()
        waitFor(card)
        Thread.sleep(500)
        assertEquals(1, asked)

        // No answer, or one that isn't a version: what was known stands.
        for (bad in listOf(null, "<html>Sign in to the Wi-Fi</html>", """{"error":"unavailable"}""")) {
            answer = bad
            val before = asked
            Update.dueAgainForTests(ctx)
            openMoly()
            assertTrue("it didn't ask", eventually { asked == before + 1 })
            waitFor(card)
            assertEquals(newerThanAny, Update.rememberedForTests(ctx))
        }

        // The number on the server is put right: gone the next time Moly opens.
        answer = """{"minVersion":"$olderThanAny"}"""
        Update.dueAgainForTests(ctx)
        openMoly()
        waitFor(text("Block an app"))
        assertNull(device.findObject(card))
        assertEquals(olderThanAny, Update.rememberedForTests(ctx))

        // And the blocker's timer asking (Moly's screen happens to be up) does the same.
        answer = """{"minVersion":"$newerThanAny"}"""
        Update.dueAgainForTests(ctx)
        Update.check(ctx, opened = false)
        waitFor(card)
    }
}
