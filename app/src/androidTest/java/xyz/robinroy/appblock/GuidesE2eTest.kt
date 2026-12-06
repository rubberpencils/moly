package xyz.robinroy.appblock

import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import xyz.robinroy.appblock.E2e.CLOCK
import xyz.robinroy.appblock.E2e.device
import xyz.robinroy.appblock.E2e.freshState
import xyz.robinroy.appblock.E2e.openHome
import xyz.robinroy.appblock.E2e.scrollTo
import xyz.robinroy.appblock.E2e.text
import xyz.robinroy.appblock.E2e.waitFor
import xyz.robinroy.appblock.E2e.waitStill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The reading pages behind the About button, and the links at its foot. */
@RunWith(AndroidJUnit4::class)
class GuidesE2eTest {

    @get:Rule(order = 0)
    val leave = E2e.Cleanup { device.pressBack(); device.pressHome() }

    @get:Rule(order = 1)
    val screenshotOnFailure = E2e.ScreenshotOnFailure()

    @Test
    fun howItWorks_showsTheRollingWindowUnderTheLoop() {
        // A rule, so home has no empty state with its own "How it works" link.
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        openHome()
        waitFor(By.desc("About")).click()
        // Below the permissions and the usage stats switch: a scroll away on a small screen.
        scrollTo(text("How it works"))
        waitStill(text("How it works")).click()

        val heading = waitFor(text("A few minutes, on a loop")).visibleBounds
        val window = waitFor(By.descContains("ageing out of the last two hours")).visibleBounds
        assertTrue("the rolling window ($window) isn't on screen", window.width() > 0 && window.height() > 0)
        assertTrue("the rolling window ($window) isn't under the loop's heading ($heading)",
            window.top >= heading.bottom)
    }

    @Test
    fun about_linksToTheDiscordServer() {
        freshState(mapOf(CLOCK to Rule(allowMin = 5, windowMin = 120)))
        openHome()
        waitFor(By.desc("About")).click()
        val line = text("Join our Discord server.")
        scrollTo(line)

        // Catch what the tap opens instead of letting a browser take the screen.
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
            waitStill(line).click()
            val until = System.currentTimeMillis() + E2e.WAIT
            while (opened == null && System.currentTimeMillis() < until) Thread.sleep(100)
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        assertEquals("the tap didn't open a link", Intent.ACTION_VIEW, opened?.action)
        assertEquals(Uri.parse("https://discord.gg/4Mm77Mkytw"), opened?.data)
    }
}
