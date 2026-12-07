package xyz.robinroy.appblock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import java.net.URL
import kotlin.concurrent.thread

/**
 * Whether this build is too old to go on with, and the way to a newer one
 * (the rules are in Storage's "updates"). The server names the oldest
 * version still allowed; a build older than it asks to be updated on the
 * home screen, the wall and the widget, and blocks as before. Nothing
 * here may throw into its callers: the blocker asks from its wall and its
 * timer, and they matter more than this.
 */
object Update {

    private const val TAG = "Update"
    /** Play's update screen answers under this request code; nothing reads the answer (the screens ask the version, not Play). */
    const val REQUEST = 8108

    /**
     * Asks the server and returns its answer's body. Null in a debug
     * build: no test or development build asks trymoly.com (the e2e tests
     * put their own answer here).
     */
    @Volatile var fetch: (() -> String?)? = if (BuildConfig.DEBUG) null else ::fetchFromServer

    /** Google Play's side of the Update button, so the e2e tests can stand in for it. */
    interface Play {
        /** Open Play's update screen over `activity`; `otherwise` runs if Play has no update to give or couldn't say. */
        fun start(activity: Activity, otherwise: () -> Unit)
    }

    @Volatile var play: Play = GooglePlay

    /** The home screen, while it's showing: told when this build becomes too old or stops being so. */
    @Volatile var onChange: (() -> Unit)? = null

    @Volatile private var asking = false

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(Storage.UPDATE_PREFS, Context.MODE_PRIVATE)

    /** Whether the server's oldest allowed version is newer than this build. Never throws; unsure is no. */
    fun tooOld(ctx: Context): Boolean = try {
        Storage.tooOld(BuildConfig.VERSION_NAME, prefs(ctx).getString("minVersion", null))
    } catch (e: Exception) { false }

    /**
     * Ask the server if it's time (`opened`: Moly's own screen came up,
     * which asks sooner while the build is too old). The answer is kept;
     * if it changes what this build is, the wall, the widget and the home
     * screen are drawn again. Never throws.
     */
    fun check(ctx: Context, opened: Boolean) {
        try {
            val fetch = fetch ?: return
            if (asking) return
            val app = ctx.applicationContext
            if (!Storage.updateCheckDue(prefs(app).getLong("lastAnswer", 0), System.currentTimeMillis(), tooOld(app), opened)) return
            asking = true
            thread(name = "update") {
                try {
                    val min = Storage.minVersionFrom(fetch())
                    if (min != null) {
                        prefs(app).edit().putLong("lastAnswer", System.currentTimeMillis()).apply()
                        remember(app, min)
                    }
                } catch (e: Exception) {
                    Log.i(TAG, "no answer: $e")
                } finally { asking = false }
            }
        } catch (e: Exception) { Log.w(TAG, "check failed", e) }
    }

    /** Keep what the server said, and redraw what shows it if this build changed sides. */
    private fun remember(app: Context, min: String?) {
        val was = tooOld(app)
        prefs(app).edit().apply { if (min == null) remove("minVersion") else putString("minVersion", min) }.commit()
        val now = tooOld(app)
        if (now == was) return
        Log.i(TAG, "oldest allowed is $min, this is ${BuildConfig.VERSION_NAME}: ${if (now) "too old" else "fine"}")
        Handler(Looper.getMainLooper()).post {
            try { BlockerService.lookAgain() } catch (e: Exception) {}
            try { ScreenTimeWidget.refresh(app) } catch (e: Exception) {}
            try { onChange?.invoke() } catch (e: Exception) {}
        }
    }

    /** The Update button: Play's own update screen, or Moly's page in the Play Store if Play has nothing to show. */
    fun start(activity: Activity) {
        try {
            play.start(activity) { openListing(activity) }
        } catch (e: Exception) {
            Log.w(TAG, "couldn't start the update", e)
            openListing(activity)
        }
    }

    /** Moly's page in the Play Store app, or on the web without one. */
    fun listing(pkg: String, inStore: Boolean): Intent = Intent(Intent.ACTION_VIEW,
        Uri.parse(if (inStore) "market://details?id=$pkg" else "https://play.google.com/store/apps/details?id=$pkg"))
        .apply { if (inStore) setPackage("com.android.vending") }

    private fun openListing(activity: Activity) {
        try {
            activity.startActivity(listing(activity.packageName, inStore = true))
        } catch (e: Exception) {
            try { activity.startActivity(listing(activity.packageName, inStore = false)) } catch (e: Exception) {}
        }
    }

    /** GET /api/min-version: sends nothing about the phone. */
    fun fetchFromServer(): String? {
        val conn = Net.open(URL("${Feedback.apiBase}/api/min-version"))
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.useCaches = false
        conn.setRequestProperty("User-Agent", "Moly")
        try {
            if (conn.responseCode != 200) return null
            // A version and its braces: anything long isn't the answer.
            val bytes = conn.inputStream.use { it.readBytes() }
            return if (bytes.size > 2048) null else String(bytes, Charsets.UTF_8)
        } finally { conn.disconnect() }
    }

    /** Google's In-App Updates library: Play's full-screen "immediate" update, which installs and restarts Moly. */
    private object GooglePlay : Play {
        override fun start(activity: Activity, otherwise: () -> Unit) {
            val manager = AppUpdateManagerFactory.create(activity.applicationContext)
            manager.appUpdateInfo
                .addOnSuccessListener { info ->
                    val started = try {
                        val options = AppUpdateOptions.newBuilder(AppUpdateType.IMMEDIATE).build()
                        // One Play has ready, or one this button started and the user left half way.
                        val there = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE ||
                            info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
                        there && info.isUpdateTypeAllowed(options) && !activity.isFinishing &&
                            manager.startUpdateFlowForResult(info, activity, options, REQUEST)
                    } catch (e: Exception) {
                        Log.w(TAG, "Play's update screen didn't open", e)
                        false
                    }
                    if (!started) otherwise()
                }
                .addOnFailureListener { e ->
                    Log.i(TAG, "Play couldn't say: $e")
                    otherwise()
                }
        }
    }

    // ---- for the e2e tests ----

    /** Nothing known, nobody to ask and the real Play: as on a new install of a debug build. */
    fun resetForTests(ctx: Context) {
        remember(ctx.applicationContext, null)
        prefs(ctx).edit().clear().commit()
        fetch = if (BuildConfig.DEBUG) null else ::fetchFromServer
        play = GooglePlay
    }

    /** As if the server had said `min` (null: nothing yet), and not asked since. */
    fun rememberForTests(ctx: Context, min: String?) {
        prefs(ctx).edit().remove("lastAnswer").commit()
        remember(ctx.applicationContext, min)
    }

    /** As if the last answer were long ago: the next look asks again. */
    fun dueAgainForTests(ctx: Context) {
        prefs(ctx).edit().remove("lastAnswer").commit()
    }

    /** What the server last said, as kept. */
    fun rememberedForTests(ctx: Context): String? = prefs(ctx).getString("minVersion", null)
}
