package io.github.amandhakar.contacts.call

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import io.github.amandhakar.contacts.data.Prefs
import io.github.amandhakar.contacts.util.IncomingCallRules
import io.github.amandhakar.contacts.util.Telemetry

/** Decides whether a ringing call opens the full call screen, and the Android settings that need to allow it. */
object IncomingScreen {
    /** Why the last decision was made, shown in Settings so a call that didn't open can be explained. */
    @Volatile var lastDecision: String? = null
        private set

    fun shouldOpen(ctx: Context): Boolean = try {
        val keyguard = ctx.getSystemService(KeyguardManager::class.java)
        val power = ctx.getSystemService(PowerManager::class.java)
        val locked = keyguard?.isKeyguardLocked == true
        val screenOn = power?.isInteractive != false
        val fg = if (locked || !screenOn) null else foregroundApp(ctx)
        val open = IncomingCallRules.shouldOpenCallScreen(
            Prefs(ctx).autoOpenCallScreen, locked, screenOn, fg, ctx.packageName, homePackages(ctx),
        )
        lastDecision = when {
            !Prefs(ctx).autoOpenCallScreen -> "off in Settings"
            locked || !screenOn -> "opened (locked or screen off)"
            fg == null -> if (hasUsageAccess(ctx)) "not opened (couldn't tell which app was in front)" else "not opened (usage access is off)"
            open -> "opened ($fg was in front)"
            else -> "not opened, another app was in front"
        }
        open
    } catch (e: Exception) {
        Telemetry.nonFatal("incoming_should_open", e)
        false
    }

    /** The package of the app opened last, from usage stats over the past few hours, or null without usage access. */
    private fun foregroundApp(ctx: Context): String? {
        if (!hasUsageAccess(ctx)) return null
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(now - 6 * 60 * 60 * 1000L, now) ?: return null
        val e = UsageEvents.Event()
        var last: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == IncomingCallRules.RESUMED) last = e.packageName
        }
        return last
    }

    /** Every installed home screen app (HyperOS: com.miui.home). The Settings fallback home is left out. */
    private fun homePackages(ctx: Context): Set<String> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val pm = ctx.packageManager
        val all = pm.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }
        val default = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        return (all + listOfNotNull(default)).filter { it != "com.android.settings" && it != "android" }.toSet()
    }

    fun hasUsageAccess(ctx: Context): Boolean = try {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) { false }

    fun usageAccessIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).setData(Uri.fromParts("package", ctx.packageName, null))

    /** Android 14 can take back the full-screen call permission; a default phone app normally keeps it. */
    fun canUseFullScreen(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 34 || ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    fun fullScreenIntent(ctx: Context): Intent =
        if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).setData(Uri.fromParts("package", ctx.packageName, null))
        else appDetails(ctx)

    /** Xiaomi / HyperOS own permission page ("Display pop-up windows while running in background", "Show on lock screen"). */
    fun xiaomiPermissionsIntent(ctx: Context): Intent =
        Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", ctx.packageName)

    fun appDetails(ctx: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.fromParts("package", ctx.packageName, null))

    fun isXiaomi(): Boolean = Build.MANUFACTURER.equals("Xiaomi", true) || Build.BRAND.equals("POCO", true) || Build.BRAND.equals("Redmi", true)

    /** Opens the first of these that the phone has. */
    fun open(ctx: Context, vararg intents: Intent) {
        for (i in intents) {
            try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
        }
    }
}
