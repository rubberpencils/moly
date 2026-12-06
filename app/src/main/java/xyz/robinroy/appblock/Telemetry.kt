package xyz.robinroy.appblock

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import java.net.URL
import java.util.TimeZone
import kotlin.concurrent.thread

/**
 * The usage counts Moly sends its maker: a day's worth, once that day is
 * over (what they are, and the rules, are in Storage's "usage counts").
 * Nothing here knows an app's name. It counts only once Moly has been
 * set up on this phone (the blocker has started here), and while "Share
 * usage stats" is on; there is no scheduler, so a finished day goes out
 * when the blocker's hourly timer or Moly's own screen next looks.
 */
object Telemetry {

    private const val TAG = "Telemetry"
    private val lock = Any()
    @Volatile private var sending = false

    /**
     * Sends a day's body to the server: its status. Null in a debug build,
     * which sends nothing: a developer's phone and the tests' emulators
     * aren't users. The e2e tests put their own here.
     */
    @Volatile var post: ((String) -> Int)? = if (BuildConfig.DEBUG) null else ::postToServer

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(Storage.TELEMETRY_PREFS, Context.MODE_PRIVATE)

    private fun today() = Storage.dayOf(System.currentTimeMillis(), TimeZone.getDefault())

    /**
     * Whether Moly has been set up on this phone: its blocker has started
     * here at least once. It stays so with the blocker off again, which is
     * a thing its maker wants to hear of.
     */
    fun isSetUp(ctx: Context): Boolean = prefs(ctx).getBoolean("setUp", false)

    /**
     * The blocker has started, its one caller says: the user switched it
     * on, or Android brought it back after a restart or an update.
     */
    fun blockerStarted(ctx: Context) {
        if (!isSetUp(ctx)) prefs(ctx).edit().putBoolean("setUp", true).apply()
    }

    /** "Share usage stats": on unless the user switched it off. */
    fun shared(ctx: Context): Boolean = prefs(ctx).getBoolean("shared", true)

    /** Switched off, what was counted and not yet sent goes too. */
    fun setShared(ctx: Context, on: Boolean) = synchronized(lock) {
        prefs(ctx).edit().putBoolean("shared", on).apply { if (!on) remove("days") }.apply()
    }

    private fun active(ctx: Context) = isSetUp(ctx) && shared(ctx)

    private fun days(ctx: Context) = Storage.telemetryDaysFromJson(prefs(ctx).getString("days", null))

    /** One more of `what` today; with none, today is only marked as a day Moly ran. Never throws: nothing waits on a count. */
    fun count(ctx: Context, what: Storage.Count? = null) {
        try {
            if (!active(ctx)) return
            synchronized(lock) {
                val before = days(ctx)
                val now = Storage.counted(before, today(), what)
                if (now != before) prefs(ctx).edit().putString("days", Storage.telemetryDaysToJson(now)).apply()
            }
        } catch (e: Exception) { Log.w(TAG, "count failed", e) }
    }

    /** Moly is running today: mark the day, and send the finished ones if it's time. */
    fun alive(ctx: Context) {
        count(ctx)
        sendIfDue(ctx)
    }

    /** What Moly says about itself with a day's counts. */
    fun about(ctx: Context): Storage.TelemetryAbout {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val installer = try {
            if (Build.VERSION.SDK_INT >= 30) ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
            else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
        } catch (e: Exception) { null }
        val strict = Storage.loadStrict(ctx)
        val feeds = Storage.loadFeedBlocks(ctx)
        val installed = Storage.noteInstallTimes(ctx, Feedback.androidInstallTimes(ctx)).first
        return Storage.TelemetryAbout(
            installDay = Storage.dayOf(installed, TimeZone.getDefault()),
            appVersion = info.versionName ?: "unknown",
            appBuild = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
                else @Suppress("DEPRECATION") info.versionCode.toLong(),
            androidSdk = Build.VERSION.SDK_INT,
            deviceMaker = Build.MANUFACTURER ?: "",
            deviceModel = Build.MODEL ?: "",
            installSource = Storage.installSource(installer),
            accessibility = accessibilityOn(ctx),
            batteryExempt = batteryExempt(ctx),
            usageAccess = usageAccessGranted(ctx),
            notifications = ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
            limitedApps = Storage.loadRules(ctx).size,
            shortsBlock = "com.google.android.youtube" in feeds,
            reelsBlock = "com.instagram.android" in feeds,
            strict = Storage.strictWord(strict),
            strictPass = strict.pass != null,
        )
    }

    /**
     * Sends the finished days, oldest first, off the calling thread, if
     * any is waiting and the last try was long enough ago
     * (Storage.telemetryDue). A day the server took, or refused for good,
     * is forgotten; at the first that doesn't get through, the rest wait.
     */
    fun sendIfDue(ctx: Context) {
        try {
            val post = post ?: return
            if (sending || !active(ctx)) return
            val now = System.currentTimeMillis()
            val today = today()
            val kept = days(ctx)
            if (!Storage.telemetryDue(kept.keys, today, prefs(ctx).getLong("lastTry", 0), now)) return
            sending = true
            prefs(ctx).edit().putLong("lastTry", now).apply()
            val app = ctx.applicationContext
            thread(name = "telemetry") {
                try {
                    val about = about(app)
                    val sender = Storage.senderId(app)
                    for (day in Storage.finishedDays(kept.keys, today)) {
                        val status = post(Storage.telemetryBody(sender, day, kept.getValue(day), about))
                        val sent = Storage.telemetrySent(status)
                        Log.i(TAG, "$day: HTTP $status, ${sent.name.lowercase()}")
                        if (sent == Storage.TelemetrySent.LATER) break
                        synchronized(lock) {
                            prefs(app).edit().putString("days", Storage.telemetryDaysToJson(days(app) - day)).apply()
                        }
                    }
                } catch (e: Exception) { Log.w(TAG, "send failed", e) } finally { sending = false }
            }
        } catch (e: Exception) { Log.w(TAG, "send failed", e) }
    }

    private fun postToServer(body: String): Int {
        val conn = Net.open(URL("${Feedback.apiBase}/api/telemetry"))
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.useCaches = false
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("User-Agent", "Moly")
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            return conn.responseCode
        } finally { conn.disconnect() }
    }

    // ---- for the e2e tests ----

    /** Nothing counted, not set up, the switch on, and nowhere to send: as on a new install of a debug build. */
    fun resetForTests(ctx: Context) {
        prefs(ctx).edit().clear().commit()
        post = if (BuildConfig.DEBUG) null else ::postToServer
    }

    /** The days kept and not yet sent, with their counts. */
    fun keptForTests(ctx: Context): Map<String, Map<Storage.Count, Int>> = days(ctx)

    /** As if these days had been counted, and no send tried yet. */
    fun seedForTests(ctx: Context, days: Map<String, Map<Storage.Count, Int>>) {
        prefs(ctx).edit().putString("days", Storage.telemetryDaysToJson(days)).remove("lastTry").commit()
    }

    /** Whether a send is under way. */
    fun sendingForTests(): Boolean = sending
}
