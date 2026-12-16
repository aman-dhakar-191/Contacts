package io.github.amandhakar.contacts.call

import android.os.Bundle
import android.telecom.Call
import android.telecom.TelecomManager
import java.util.Collections
import java.util.WeakHashMap

/**
 * Calls an AI agent placed through Contacts' agent tools. They get a live notification that says an agent
 * is calling, with Hang up, instead of the full call screen (unless the user wants the full screen).
 * Marked two ways, because some phones drop custom extras: an extra on the outgoing call, and a short-lived
 * note of the number that the next outgoing call is matched against.
 */
object AgentCalls {
    private const val EXTRA_AGENT = "io.github.amandhakar.contacts.AGENT_CALL"
    private const val MATCH_MS = 30_000L

    private data class Pending(val digits: String, val agent: String, val at: Long)
    @Volatile private var pending: Pending? = null
    private val calls = Collections.synchronizedMap(WeakHashMap<Call, String>())

    /** Extras for TelecomManager.placeCall, and remembers the number for [claim]. */
    fun extrasFor(number: String, agent: String): Bundle {
        pending = Pending(digits(number), agent, System.currentTimeMillis())
        return Bundle().apply {
            putBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS, Bundle().apply { putString(EXTRA_AGENT, agent) })
        }
    }

    /** Called for every new call: true when an agent placed it. */
    fun claim(call: Call, number: String, incoming: Boolean): Boolean {
        if (incoming) return false
        val fromExtra = try { call.details.intentExtras?.getString(EXTRA_AGENT) } catch (_: Exception) { null }
        val p = pending
        val fromNote = p?.takeIf {
            System.currentTimeMillis() - it.at < MATCH_MS && it.digits.isNotEmpty() && digits(number).endsWith(it.digits.takeLast(10))
        }?.agent
        val agent = fromExtra ?: fromNote ?: return false
        pending = null
        calls[call] = agent
        return true
    }

    /** The agent that placed this call, or null for a call the user made. */
    fun agentFor(call: Call): String? = calls[call]

    private fun digits(n: String) = n.filter { it.isDigit() }
}
