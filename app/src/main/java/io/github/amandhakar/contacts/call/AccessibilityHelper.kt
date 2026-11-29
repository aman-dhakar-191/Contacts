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
