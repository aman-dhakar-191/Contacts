package io.github.amandhakar.contacts.call

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.telecom.Call
import io.github.amandhakar.contacts.data.Prefs
import io.github.amandhakar.contacts.util.IncomingCallRules
import io.github.amandhakar.contacts.util.Telemetry

/**
 * "Ring through Do Not Disturb" for chosen contacts.
 *
 * Android decides that a call is silenced by Do Not Disturb before this app hears of the call, so turning DND off at
 * that point doesn't make Android ring. Instead, for a chosen contact: with Do Not Disturb access, DND is lifted while
 * the call rings and this app plays the ringtone at the normal ring volume; without it, the ringtone plays on the alarm
 * channel (which Do Not Disturb lets through by default). DND is put back the moment the call stops ringing (answered,
 * declined or missed), and on the next start if the app was killed in between.
 */
object DndBypass {
    private var ringingFor: Call? = null
    private var player: MediaPlayer? = null
    private var vibrating = false

    fun hasAccess(ctx: Context): Boolean = ctx.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted

    fun accessIntent(): Intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)

    /** Called while [call] rings and the caller is known. Does nothing unless the contact is chosen and DND would silence the call. */
    @Synchronized fun maybeStart(ctx: Context, call: Call, contactId: Long?, number: String) {
        if (ringingFor != null) return
        val prefs = Prefs(ctx)
        val marked = contactId != null && prefs.ringsThroughDnd(contactId)
        if (!marked) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val filter = nm.currentInterruptionFilter
        val allows = systemAllows(nm, number)
        if (!IncomingCallRules.shouldRingThroughDnd(true, filter, allows)) {
            RecordingLog.add(ctx, "ring through DND: not needed (DND filter $filter, Android allows: $allows)")
            return
        }
        ringingFor = call
        val lifted = if (nm.isNotificationPolicyAccessGranted) {
            try {
                if (prefs.dndRestoreFilter < 0) prefs.dndRestoreFilter = filter
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                true
            } catch (e: Exception) { Telemetry.nonFatal("dnd_lift", e); false }
        } else false
        RecordingLog.add(ctx, "ring through DND: ringing (DND filter $filter, " + if (lifted) "DND lifted)" else "no DND access, alarm channel)")
        play(ctx, lifted)
    }

    /** Called when a call stops ringing or ends. Stops the ringtone and puts Do Not Disturb back. */
    @Synchronized fun stop(ctx: Context, call: Call?) {
        if (call != null && ringingFor != null && call != ringingFor) return
        ringingFor = null
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        if (vibrating) {
            vibrating = false
            try { ctx.getSystemService(Vibrator::class.java)?.cancel() } catch (_: Exception) {}
        }
        restore(ctx)
    }

    /** Puts back a DND setting saved before a call rang through it, if the user hasn't changed it since. */
    @Synchronized fun restore(ctx: Context) {
        val prefs = Prefs(ctx)
        val saved = prefs.dndRestoreFilter
        if (saved < 0) return
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.isNotificationPolicyAccessGranted && nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) {
                nm.setInterruptionFilter(saved)
                RecordingLog.add(ctx, "ring through DND: Do Not Disturb turned back on")
            }
        } catch (e: Exception) {
            Telemetry.nonFatal("dnd_restore", e)
        }
        prefs.dndRestoreFilter = -1
    }

    /** Android's own answer to "would this caller ring through DND?", where the phone lets the dialer ask. */
    private fun systemAllows(nm: NotificationManager, number: String): Boolean? {
        if (Build.VERSION.SDK_INT < 33 || number.isBlank()) return null
        return try {
            nm.javaClass.getMethod("matchesCallFilter", Uri::class.java).invoke(nm, Uri.fromParts("tel", number, null)) as? Boolean
        } catch (_: Throwable) { null }
    }

    private fun play(ctx: Context, lifted: Boolean) {
        try {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val usage = if (lifted) AudioAttributes.USAGE_NOTIFICATION_RINGTONE else AudioAttributes.USAGE_ALARM
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(ctx, uri)
                isLooping = true
                prepare()
                start()
            }
        } catch (e: Exception) {
            Telemetry.nonFatal("dnd_ring", e)
            RecordingLog.add(ctx, "ring through DND: couldn't play the ringtone (${e.javaClass.simpleName})")
        }
        try {
            val v = ctx.getSystemService(Vibrator::class.java)
            if (v != null && v.hasVibrator()) {
                @Suppress("DEPRECATION")
                v.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0, 1000, 1000), 0),
                    AudioAttributes.Builder().setUsage(if (lifted) AudioAttributes.USAGE_NOTIFICATION_RINGTONE else AudioAttributes.USAGE_ALARM).build(),
                )
                vibrating = true
            }
        } catch (_: Exception) {}
    }
}
