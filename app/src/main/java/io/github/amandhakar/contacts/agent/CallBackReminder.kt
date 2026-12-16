package io.github.amandhakar.contacts.agent

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import io.github.amandhakar.contacts.R

/**
 * A reminder to call someone back, set by an agent's remind_to_call_back tool. At the time, a notification says who
 * to call; tapping it opens the dialer with the number. Reminders don't survive a restart of the phone.
 */
object CallBackReminder {
    private const val CHANNEL = "call_back_reminders"
    private const val EXTRA_NUMBER = "number"
    private const val EXTRA_WHO = "who"
    private const val EXTRA_NOTE = "note"

    fun schedule(context: Context, number: String, who: String, note: String?, atMillis: Long) {
        val intent = Intent(context, Receiver::class.java)
            .putExtra(EXTRA_NUMBER, number).putExtra(EXTRA_WHO, who).putExtra(EXTRA_NOTE, note)
        val pi = PendingIntent.getBroadcast(context, requestCode(number), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // Inexact, so it needs no exact-alarm permission: Android may deliver it a few minutes late.
        context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
    }

    private fun requestCode(number: String) = 9000 + (number.filter { it.isDigit() }.takeLast(10).hashCode() and 0xfff)

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val number = intent.getStringExtra(EXTRA_NUMBER) ?: return
            val who = intent.getStringExtra(EXTRA_WHO) ?: number
            val note = intent.getStringExtra(EXTRA_NOTE)
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Call-back reminders", NotificationManager.IMPORTANCE_HIGH))
            val dial = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = PendingIntent.getActivity(context, requestCode(number), dial, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val text = note?.takeIf { it.isNotBlank() } ?: "Tap to call back"
            nm.notify(requestCode(number), NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_call)
                .setContentTitle("Call back $who")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build())
        }
    }
}
