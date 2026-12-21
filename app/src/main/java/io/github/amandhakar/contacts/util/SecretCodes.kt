package io.github.amandhakar.contacts.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telephony.TelephonyManager

/**
 * Secret dialer codes like *#*#284#*#*. A default phone app has to spot these itself and hand them to Android, which
 * sends the code to the system app that listens for it (HyperOS bug report, testing menu and so on). Works like AOSP
 * Dialer's SpecialCharSequenceMgr: runs as soon as the full pattern is typed, or when Call is pressed.
 */
object SecretCodes {
    private val pattern = Regex("""^\*#\*#([0-9A-Za-z]+)#\*#\*$""")

    /** The code inside *#*#<code>#*#*, or null if [input] isn't a secret code. */
    fun parse(input: String): String? = pattern.matchEntire(input.trim())?.groupValues?.get(1)

    /** Hands [code] to Android. Returns false if Android refused it. */
    fun send(ctx: Context, code: String): Boolean {
        // Android 8+: the default phone app may ask the phone process to broadcast the code.
        try {
            ctx.getSystemService(TelephonyManager::class.java).sendDialerSpecialCode(code)
            Telemetry.event("secret_code_sent")
            return true
        } catch (_: SecurityException) {
            // Not the default phone app (or no carrier privileges): fall through to the broadcast.
        } catch (_: Exception) {
        }
        // Older way. Android only delivers this from apps it trusts, but some phones still accept it.
        val uri = Uri.parse("android_secret_code://$code")
        var sent = false
        for (action in listOf("android.telephony.action.SECRET_CODE", "android.provider.Telephony.SECRET_CODE")) {
            try {
                ctx.sendBroadcast(Intent(action, uri))
                sent = true
            } catch (_: Exception) {
            }
        }
        Telemetry.event(if (sent) "secret_code_broadcast" else "secret_code_failed")
        return sent
    }
}
