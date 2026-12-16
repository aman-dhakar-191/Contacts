package io.github.amandhakar.contacts.agent

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.telecom.TelecomManager
import io.github.amandhakar.agenttools.AgentTool
import io.github.amandhakar.agenttools.AgentToolService
import io.github.amandhakar.agenttools.ToolResult
import io.github.amandhakar.agenttools.schema
import io.github.amandhakar.contacts.data.CallLogRepo
import io.github.amandhakar.contacts.data.ContactsRepo
import io.github.amandhakar.contacts.data.PhoneDedupe
import io.github.amandhakar.contacts.data.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Contacts' tools for AI agents (Agent Tools SDK). Off until the user turns on
 * Settings > AI agents. Each agent app must also be allowed once from a notification,
 * and placing a call asks again on the phone every time.
 */
class ContactsAgentTools : AgentToolService() {

    override fun isEnabled(): Boolean = Prefs(this).agentTools

    override fun instructions(): String =
        "Read the user's contacts and call log, and place a call after the user confirms on the phone. " +
            "Search first, then use the contact's id or number."

    override fun tools(): List<AgentTool> = listOf(searchContacts, getContact, recentCalls, callNumber)

    private fun need(permission: String, what: String) {
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Contacts isn't allowed to $what. Open Contacts > Settings > Permissions.")
        }
    }

    private fun digits(s: String) = s.filter { it.isDigit() }

    private fun phonesJson(groups: List<PhoneDedupe.Group>) = JSONArray().apply {
        groups.forEach { put(JSONObject().put("number", it.number).put("label", it.label)) }
    }

    private val searchContacts = AgentTool(
        name = "search_contacts",
        title = "Search contacts",
        description = "Finds contacts whose name contains the query, or whose number contains its digits. " +
            "Returns id, name, starred and phone numbers.",
        inputSchema = schema {
            string("query", "Part of a name, or at least 3 digits of a number", required = true)
            integer("limit", "Most results to return (default 10)", min = 1, max = 25)
        },
    ) { args ->
        need(Manifest.permission.READ_CONTACTS, "read contacts")
        val query = args.optString("query").trim()
        require(query.isNotEmpty()) { "query is empty" }
        val limit = args.optInt("limit", 10).coerceIn(1, 25)
        val repo = ContactsRepo(this)
        val phones = repo.allPhones()
        val q = query.lowercase()
        val qDigits = digits(query).takeIf { it.length >= 3 }
        val hits = repo.contacts().filter { c ->
            c.name.lowercase().contains(q) ||
                (qDigits != null && phones[c.id].orEmpty().any { digits(it.number).contains(qDigits) })
        }
        val list = JSONArray()
        hits.take(limit).forEach { c ->
            list.put(JSONObject()
                .put("id", c.id)
                .put("name", c.name)
                .put("starred", c.starred)
                .put("phones", phonesJson(PhoneDedupe.collapse(phones[c.id].orEmpty()))))
        }
        ToolResult.json(JSONObject().put("total", hits.size).put("contacts", list))
    }

    private val getContact = AgentTool(
        name = "get_contact",
        title = "Get a contact",
        description = "Returns one contact's numbers, emails and the accounts it's saved in, by the id from search_contacts.",
        inputSchema = schema { integer("id", "Contact id from search_contacts", required = true, min = 1) },
    ) { args ->
        need(Manifest.permission.READ_CONTACTS, "read contacts")
        val id = args.optLong("id", -1)
        val d = ContactsRepo(this).detail(id)
        if (d == null) {
            ToolResult.error("No contact with id $id")
        } else {
            ToolResult.json(JSONObject()
                .put("id", d.id)
                .put("name", d.name)
                .put("starred", d.starred)
                .put("phones", phonesJson(d.phoneGroups))
                .put("emails", JSONArray(d.emails.distinct()))
                .put("savedIn", JSONArray(d.sources.map { it.label }.distinct())))
        }
    }

    private val recentCalls = AgentTool(
        name = "recent_calls",
        title = "Recent calls",
        description = "Lists recent calls, newest first: number, contact name, incoming/outgoing/missed, time (UTC) " +
            "and length. Optionally only calls with one number.",
        inputSchema = schema {
            integer("limit", "Most calls to return (default 10)", min = 1, max = 50)
            string("number", "Only calls with this number")
        },
    ) { args ->
        need(Manifest.permission.READ_CALL_LOG, "read the call log")
        val limit = args.optInt("limit", 10).coerceIn(1, 50)
        val only = digits(args.optString("number")).takeLast(10).takeIf { it.length >= 3 }
        val calls = CallLogRepo(this).load(if (only == null) limit else 500)
            .filter { only == null || digits(it.number).endsWith(only) }
            .take(limit)
        val list = JSONArray()
        calls.forEach { c ->
            list.put(JSONObject()
                .put("number", c.number)
                .put("name", c.cachedName ?: JSONObject.NULL)
                .put("type", callType(c.type))
                .put("time", Instant.ofEpochMilli(c.date).toString())
                .put("durationSeconds", c.durationSec))
        }
        ToolResult.json(JSONObject().put("calls", list))
    }

    private fun callType(t: Int) = when (t) {
        CallLog.Calls.INCOMING_TYPE -> "incoming"
        CallLog.Calls.OUTGOING_TYPE -> "outgoing"
        CallLog.Calls.MISSED_TYPE -> "missed"
        CallLog.Calls.REJECTED_TYPE -> "rejected"
        CallLog.Calls.BLOCKED_TYPE -> "blocked"
        CallLog.Calls.VOICEMAIL_TYPE -> "voicemail"
        else -> "other"
    }

    private fun cleanNumber(raw: String): String {
        val n = raw.trim().filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        require(digits(n).length >= 3) { "That isn't a phone number" }
        return n
    }

    private val callNumber = AgentTool(
        name = "call_number",
        title = "Call a number",
        description = "Places a phone call. The user must tap \"Do it\" on the phone first; nothing happens otherwise.",
        inputSchema = schema { string("number", "Phone number to call, as listed for the contact", required = true) },
        readOnly = false,
        confirm = { args ->
            val n = cleanNumber(args.optString("number"))
            val name = ContactsRepo(this).lookup(n)?.name
            if (name != null) "Call $name ($n) now?" else "Call $n now?"
        },
    ) { args ->
        need(Manifest.permission.CALL_PHONE, "place calls")
        val n = cleanNumber(args.optString("number"))
        getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", n, null), Bundle())
        ToolResult.text("Calling $n on the phone.")
    }
}
