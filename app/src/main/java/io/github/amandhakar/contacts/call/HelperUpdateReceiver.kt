package io.github.amandhakar.contacts.call

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/**
 * Runs right after the app is updated. Android stops the Accessibility helper during the update and some phones (HyperOS)
 * then leave it as "Not working". A few seconds later this switches it off and on where the app may ([AccessibilityHelper.canRepair]),
 * and otherwise posts a notification that opens the setting.
 */
class HelperUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext
        val done = goAsync()
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                if (AccessibilityHelper.isEnabled(app) && !AccessibilityHelper.isConnected(app) &&
                    !AccessibilityHelper.repairIfStopped(app, "after the app update")
                ) {
                    RecordingLog.add(app, "accessibility helper stopped after the app update; asked to turn it off and on")
                    notifyStopped(app)
                }
            } catch (_: Exception) {
            } finally {
                done.finish()
            }
        }, 4_000)
    }

    private fun notifyStopped(ctx: Context) {
        try {
            Notifications.createChannels(ctx)
            val open = PendingIntent.getActivity(
                ctx, 7301, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = Notification.Builder(ctx, Notifications.CH_RECORDING)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Turn the Accessibility helper off and on")
                .setContentText("The update stopped it, so call recording may be silent until you do.")
                .setStyle(Notification.BigTextStyle().bigText("The update stopped it, so call recording may be silent until you do. Tap, open Contacts, and switch it off and on."))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            ctx.getSystemService(NotificationManager::class.java).notify(7301, n)
        } catch (_: Exception) {}
    }
}
