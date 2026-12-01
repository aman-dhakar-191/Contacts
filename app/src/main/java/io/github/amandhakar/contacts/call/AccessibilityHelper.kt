package io.github.amandhakar.contacts.call

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import io.github.amandhakar.contacts.util.RecordingDiagnostics

/**
 * Does nothing. Having it enabled changes what some phones let the app record, so the recording test can try it.
 * It runs in its own small process (":a11y" in the manifest), so a crash elsewhere in the app doesn't take it down:
 * when its process dies, Android marks it "Not working" and won't start it again until it's switched off and on.
 */
class AccessibilityHelper : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    companion object {
        /** On in Android Settings > Accessibility. Says nothing about whether Android is actually running it. */
        fun isEnabled(ctx: Context): Boolean {
            val me = ComponentName(ctx, AccessibilityHelper::class.java).flattenToString()
            val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return enabled.split(':').any { it.equals(me, ignoreCase = true) }
        }

        /**
         * Android has the helper connected right now. A helper that is on but whose process died ("Not working. Tap for
         * info." in Settings) is left out of this list.
         */
        fun isConnected(ctx: Context): Boolean = try {
            ctx.getSystemService(AccessibilityManager::class.java)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo?.serviceInfo?.let { s -> s.packageName == ctx.packageName && s.name == AccessibilityHelper::class.java.name } == true }
        } catch (_: Exception) { false }

        /**
         * Whether the app may switch the helper off and on itself. Needs WRITE_SECURE_SETTINGS, which only a computer can
         * grant: [GRANT_COMMAND].
         */
        fun canRepair(ctx: Context): Boolean = SELF_REPAIR_BUILD &&
            ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED

        /** False in the store build (Indus, Play), which doesn't declare WRITE_SECURE_SETTINGS. */
        val SELF_REPAIR_BUILD: Boolean = io.github.amandhakar.contacts.BuildConfig.SELF_REPAIR

        const val GRANT_COMMAND = "adb shell pm grant io.github.amandhakar.contacts android.permission.WRITE_SECURE_SETTINGS"

        /**
         * If the helper is switched on but Android isn't running it ("Not working", e.g. after an app update), switches it off
         * and on again, the same as doing it by hand in Settings. Only possible after [GRANT_COMMAND]. Returns true when it
         * did. Other apps' accessibility services are left as they were.
         */
        fun repairIfStopped(ctx: Context, why: String): Boolean {
            val app = ctx.applicationContext
            if (!canRepair(app) || isConnected(app) || !isEnabled(app)) return false
            val me = ComponentName(app, AccessibilityHelper::class.java).flattenToString()
            val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            return try {
                val cr = app.contentResolver
                Settings.Secure.putString(cr, key, RecordingDiagnostics.withoutService(Settings.Secure.getString(cr, key), me))
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    try {
                        Settings.Secure.putString(cr, key, RecordingDiagnostics.withService(Settings.Secure.getString(cr, key), me))
                        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    } catch (_: Exception) {}
                }, 700)
                RecordingLog.add(app, "accessibility helper had stopped ($why); switched it off and on")
                true
            } catch (e: Exception) {
                RecordingLog.add(app, "accessibility helper had stopped ($why); couldn't restart it: ${e.javaClass.simpleName}")
                false
            }
        }

        /** "off", "on", "on but not running" or "?". */
        fun state(ctx: Context): String = RecordingDiagnostics.helperState(
            try { isEnabled(ctx) } catch (_: Exception) { null }, isConnected(ctx),
        )

        /**
         * Opens the helper's own page in Android settings where the phone allows it (a hidden Settings action, so it may be
         * refused), otherwise the accessibility list with the helper highlighted.
         */
        fun openSettings(ctx: Context) {
            val me = ComponentName(ctx, AccessibilityHelper::class.java).flattenToString()
            val flags = Intent.FLAG_ACTIVITY_NEW_TASK
            try {
                ctx.startActivity(
                    Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, me).addFlags(flags),
                )
                return
            } catch (_: Exception) {}
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(flags)
                        .putExtra(":settings:fragment_args_key", me)
                        .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", me) }),
                )
            } catch (_: Exception) {}
        }

        /**
         * Why Android stopped this app's processes lately (newest first), e.g. "11-29 10:12 :a11y crash". Only exits after
         * [sinceMs]. This is what tells us how the helper died.
         */
        fun recentExits(ctx: Context, sinceMs: Long): List<String> = try {
            ctx.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(ctx.packageName, 0, 10)
                .filter { it.timestamp > sinceMs }
                .map { RecordingDiagnostics.exitLine(it.timestamp, it.processName.removePrefix(ctx.packageName), it.reason, it.description) }
        } catch (_: Exception) { emptyList() }
    }
}
