package io.github.amandhakar.contacts.agent

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import io.github.amandhakar.agenttools.AgentEvents
import io.github.amandhakar.agenttools.AgentTool
import io.github.amandhakar.agenttools.AgentToolService
import io.github.amandhakar.agenttools.ToolResult
import io.github.amandhakar.agenttools.schema
import io.github.amandhakar.contacts.R
import io.github.amandhakar.contacts.call.CallHub
import io.github.amandhakar.contacts.data.AccountInfo
import io.github.amandhakar.contacts.data.CallLogRepo
import io.github.amandhakar.contacts.data.ContactDraft
import io.github.amandhakar.contacts.data.ContactsRepo
import io.github.amandhakar.contacts.data.DraftEmail
import io.github.amandhakar.contacts.data.DraftPhone
import io.github.amandhakar.contacts.data.PhoneDedupe
import io.github.amandhakar.contacts.data.Prefs
import io.github.amandhakar.contacts.util.PhoneUtil
import kotlinx.coroutines.delay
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

    override fun eventsEnabled(): Boolean = Prefs(this).let { it.agentTools && it.agentEvents }

    override fun instructions(): String =
        "Read the user's contacts and call log, place a call, add or edit a contact (each after the user confirms on " +
            "the phone), and open a WhatsApp chat. Search first, then use the contact's id or number. Name search " +
            "forgives misspellings and nicknames, so check the matched name before acting. After call_number, use " +
            "call_result to hear whether the call was answered. send_sms and block_number act at once, without asking on " +
            "the phone, so get the user's OK first."

    override fun tools(): List<AgentTool> = listOf(
        searchContacts, getContact, recentCalls, missedCalls, callNumber, callResult, addContact, editContact, openWhatsApp,
        sendSms, remindToCallBack, blockNumber,
    )

    companion object {
        /** Records a missed call for agent apps, when the user has turned that on in Settings > AI agents. */
        fun recordMissedCall(ctx: Context, number: String, name: String?, nameIsGuess: Boolean) {
            val prefs = Prefs(ctx)
            if (!prefs.agentTools || !prefs.agentEvents) return
            val who = when {
                name != null && !nameIsGuess -> name
                name != null -> "$name (caller ID, not in contacts)"
                number.isNotBlank() -> number
                else -> "a hidden number"
            }
            AgentEvents.record(
                ctx, "missed_call", "Missed call from $who",
                JSONObject().put("number", number).put("name", name ?: JSONObject.NULL).put("inContacts", name != null && !nameIsGuess),
            )
        }

        private const val CH_AGENT = "agent_actions"
    }

    private fun need(permission: String, what: String) {
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Contacts isn't allowed to $what. Open Contacts > Settings > Permissions.")
        }
    }

    private fun digits(s: String) = s.filter { it.isDigit() }

    private fun phonesJson(groups: List<PhoneDedupe.Group>) = JSONArray().apply {
        groups.forEach { put(JSONObject().put("number", it.number).put("label", it.label)) }
    }

    /** contactId -> nicknames saved on the contact. */
    private fun nicknames(): Map<Long, List<String>> {
        val out = HashMap<Long, MutableList<String>>()
        contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.CommonDataKinds.Nickname.NAME),
            "${ContactsContract.Data.MIMETYPE}=?", arrayOf(ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                out.getOrPut(c.getLong(0)) { ArrayList() } += n
            }
        }
        return out
    }

    private val searchContacts = AgentTool(
        name = "search_contacts",
        title = "Search contacts",
        description = "Finds contacts by name (forgiving misspellings, sound-alike spellings, partial names and saved " +
            "nicknames) or by at least 3 digits of a number. Best matches first; each result says how it matched " +
            "(name, nickname, similar name or number). Returns id, name, starred and phone numbers.",
        inputSchema = schema {
            string("query", "A name, part of a name or nickname, or at least 3 digits of a number", required = true)
            integer("limit", "Most results to return (default 10)", min = 1, max = 25)
        },
    ) { args ->
        need(Manifest.permission.READ_CONTACTS, "read contacts")
        val query = args.optString("query").trim()
        require(query.isNotEmpty()) { "query is empty" }
        val limit = args.optInt("limit", 10).coerceIn(1, 25)
        val repo = ContactsRepo(this)
        val phones = repo.allPhones()
        val nicks = nicknames()
        val qDigits = digits(query).takeIf { it.length >= 3 && it.length * 2 >= query.filter { c -> !c.isWhitespace() }.length }
        class Hit(val c: io.github.amandhakar.contacts.data.ContactSummary, val score: Int, val how: String)
        val hits = repo.contacts().mapNotNull { c ->
            if (qDigits != null && phones[c.id].orEmpty().any { digits(it.number).contains(qDigits) }) {
                Hit(c, 115, "number")
            } else {
                val sc = NameMatch.score(query, c.name, nicks[c.id].orEmpty())
                if (sc.value > 0) Hit(c, sc.value, sc.how) else null
            }
        }.sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.c.starred })
        val list = JSONArray()
        hits.take(limit).forEach { h ->
            val c = h.c
            list.put(JSONObject()
                .put("id", c.id)
                .put("name", c.name)
                .put("matched", h.how)
                .put("starred", c.starred)
                .apply { nicks[c.id]?.let { put("nicknames", JSONArray(it)) } }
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
        description = "Places a phone call. Unless the user turned it off in Contacts' settings, they must tap \"Do it\" on the phone first, and nothing happens otherwise. The call shows as a notification that says an agent is calling, with Hang up.",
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
        val placedAt = Instant.now()
        val agent = io.github.amandhakar.agenttools.AgentTools.callingAgentLabel() ?: "An AI agent"
        getSystemService(TelecomManager::class.java).placeCall(
            Uri.fromParts("tel", n, null),
            io.github.amandhakar.contacts.call.AgentCalls.extrasFor(n, agent),
        )
        ToolResult.json(JSONObject()
            .put("calling", n)
            .put("placedAt", placedAt.toString())
            .put("next", "Use call_result with this number and placedAt to see whether it was answered and how long it lasted."))
    }

    private fun liveState(state: Int) = when (state) {
        Call.STATE_NEW, Call.STATE_CONNECTING, Call.STATE_DIALING, Call.STATE_PULLING_CALL -> "dialing or ringing"
        Call.STATE_RINGING -> "ringing on this phone"
        Call.STATE_ACTIVE -> "connected"
        Call.STATE_HOLDING -> "on hold"
        Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED -> "ending"
        else -> "in progress"
    }

    private fun sameNumber(a: String, b: String): Boolean {
        val ka = PhoneUtil.key(a); val kb = PhoneUtil.key(b)
        return ka.length >= 3 && ka == kb
    }

    private val callResult = AgentTool(
        name = "call_result",
        title = "How a call went",
        description = "Says whether a call is still going (dialing, connected and for how long) or, once it ended, " +
            "whether it was answered and how long it lasted, from the call log. Pass the number and placedAt from " +
            "call_number. wait_seconds waits for the call to end first.",
        inputSchema = schema {
            string("number", "The number that was called (default: the most recent call)")
            string("since", "Only calls from this time on (ISO 8601, e.g. placedAt from call_number)")
            integer("wait_seconds", "Wait up to this long for the call to end (default 0)", min = 0, max = 110)
        },
    ) { args ->
        need(Manifest.permission.READ_CALL_LOG, "read the call log")
        val number = args.optString("number").trim()
        val since = args.optString("since").trim().takeIf { it.isNotEmpty() }?.let {
            try { Instant.parse(it).toEpochMilli() - 5_000 } catch (_: Exception) { throw IllegalArgumentException("since must be an ISO time like 2026-12-16T05:20:00Z") }
        }
        val waitMs = args.optInt("wait_seconds", 0).coerceIn(0, 110) * 1000L
        fun live() = CallHub.calls.value.firstOrNull { number.isEmpty() || sameNumber(it.number, number) }
        val deadline = System.currentTimeMillis() + waitMs
        var current = live()
        while (current != null && System.currentTimeMillis() < deadline) {
            delay(1_000)
            current = live()
        }
        if (current != null) {
            val secs = if (current.state == Call.STATE_ACTIVE && current.connectTimeMillis > 0) {
                (System.currentTimeMillis() - current.connectTimeMillis) / 1000
            } else null
            return@AgentTool ToolResult.json(JSONObject()
                .put("status", "in progress")
                .put("state", liveState(current.state))
                .put("number", current.number)
                .put("connectedSeconds", secs ?: JSONObject.NULL)
                .put("answered", if (current.state == Call.STATE_ACTIVE || current.state == Call.STATE_HOLDING) true else JSONObject.NULL))
        }
        // The call log row can appear a moment after the call ends.
        var e: io.github.amandhakar.contacts.data.CallEntry? = null
        for (attempt in 0 until 6) {
            e = CallLogRepo(this).load(200).firstOrNull { c ->
                (number.isEmpty() || sameNumber(c.number, number)) && (since == null || c.date >= since)
            }
            if (e != null || attempt == 5) break
            delay(1_000)
        }
        if (e == null) {
            return@AgentTool ToolResult.json(JSONObject()
                .put("status", "not found")
                .put("note", "No matching call in the call log" + if (since != null) " since then." else "."))
        }
        val answered = e.durationSec > 0 && e.type != CallLog.Calls.MISSED_TYPE && e.type != CallLog.Calls.REJECTED_TYPE
        ToolResult.json(JSONObject()
            .put("status", "ended")
            .put("number", e.number)
            .put("name", e.cachedName ?: JSONObject.NULL)
            .put("type", callType(e.type))
            .put("time", Instant.ofEpochMilli(e.date).toString())
            .put("answered", answered)
            .put("durationSeconds", e.durationSec)
            .put("note", if (!answered && e.type == CallLog.Calls.OUTGOING_TYPE) "Outgoing call with 0 seconds: not answered, or cut off before it connected." else JSONObject.NULL))
    }

    // ---------- changing contacts ----------

    /** Where new contacts go: the account chosen in Settings, else the first Google account, else phone only. */
    private fun defaultAccount(repo: ContactsRepo): AccountInfo? {
        val key = Prefs(this).defaultAccount
        if (key == AccountInfo.keyOf(null, null)) return AccountInfo(null, null)
        val accts = repo.accounts()
        return accts.firstOrNull { it.key == key && it.isGoogle } ?: accts.firstOrNull { it.isGoogle }
    }

    private fun cleanEmail(raw: String): String? {
        val e = raw.trim()
        if (e.isEmpty()) return null
        require(e.contains('@') && !e.contains(' ')) { "That isn't an email address" }
        return e
    }

    private val addContact = AgentTool(
        name = "add_contact",
        title = "Add a contact",
        description = "Saves a new contact with a name, a phone number and optionally an email, to the account new " +
            "contacts go to in Contacts' settings. The user must confirm on the phone. Search first to avoid duplicates.",
        inputSchema = schema {
            string("name", "Full name", required = true)
            string("phone", "Phone number", required = true)
            string("email", "Email address")
        },
        readOnly = false,
        confirm = { args ->
            val name = args.optString("name").trim()
            require(name.isNotEmpty()) { "name is empty" }
            val n = cleanNumber(args.optString("phone"))
            val email = cleanEmail(args.optString("email"))
            "Save a new contact: $name, $n" + (email?.let { ", $it" } ?: "") + "?"
        },
    ) { args ->
        need(Manifest.permission.WRITE_CONTACTS, "change contacts")
        val name = args.optString("name").trim()
        val n = cleanNumber(args.optString("phone"))
        val email = cleanEmail(args.optString("email"))
        val repo = ContactsRepo(this)
        val account = defaultAccount(repo)
        val ok = repo.save(ContactDraft(
            id = null, rawContactId = null, name = name,
            phones = listOf(DraftPhone(ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, n)),
            emails = listOfNotNull(email?.let { DraftEmail(it) }),
            groupIds = emptySet(), account = account, photo = null,
        ))
        if (!ok) return@AgentTool ToolResult.error("Contacts couldn't save the contact.")
        val saved = repo.lookup(n)
        ToolResult.json(JSONObject()
            .put("saved", true)
            .put("id", saved?.contactId ?: JSONObject.NULL)
            .put("name", name)
            .put("savedIn", account?.name ?: "this phone"))
    }

    private fun mainGroups(rawContactId: Long): Set<Long> {
        val out = HashSet<Long>()
        contentResolver.query(
            ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.GroupMembership.GROUP_ROW_ID),
            "${ContactsContract.Data.RAW_CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE}=?",
            arrayOf(rawContactId.toString(), ContactsContract.CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE), null,
        )?.use { c -> while (c.moveToNext()) out += c.getLong(0) }
        return out
    }

    private class Edit(val draft: ContactDraft, val summary: String)

    /** Works out the change, or throws IllegalArgumentException saying why it can't be made. */
    private fun planEdit(args: JSONObject): Edit {
        val id = args.optLong("id", -1)
        val repo = ContactsRepo(this)
        val d = repo.detail(id)
            ?: throw IllegalArgumentException("No contact with id $id. Ids can change after an edit, so search again and use the new id.")
        require(repo.isShown(id)) {
            "Contact $id isn't in the contact list any more. Ids can change after an edit, so search again and use the new id."
        }
        val raw = d.rawContactId
        require(raw != null && d.sources.any { it.id == raw && !it.readOnly }) {
            "${d.name} is only saved in accounts that only their own app can change (such as WhatsApp), so Contacts can't edit it."
        }
        val newName = args.optString("name").trim().takeIf { it.isNotEmpty() && it != d.name }
        val addPhone = args.optString("add_phone").trim().takeIf { it.isNotEmpty() }?.let { cleanNumber(it) }
        val removePhone = args.optString("remove_phone").trim().takeIf { it.isNotEmpty() }?.let { cleanNumber(it) }
        val addEmail = cleanEmail(args.optString("add_email"))
        require(newName != null || addPhone != null || removePhone != null || addEmail != null) { "Nothing to change" }

        val editable = d.phones.filter { !it.readOnly && it.dataId != null }
        var phones = editable.map { DraftPhone(it.type, it.number, it.dataId, it.rawContactId, it.source) }
        if (removePhone != null) {
            val before = phones.size
            phones = phones.filter { !sameNumber(it.number, removePhone) }
            if (phones.size == before) {
                val elsewhere = d.phones.any { sameNumber(it.number, removePhone) }
                throw IllegalArgumentException(
                    if (elsewhere) "$removePhone is saved in an account Contacts can't change (such as WhatsApp)."
                    else "${d.name} has no number $removePhone",
                )
            }
        }
        if (addPhone != null) {
            require(d.phones.none { sameNumber(it.number, addPhone) }) { "${d.name} already has $addPhone" }
            phones = phones + DraftPhone(ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE, addPhone)
        }
        val editableEmails = d.emailRows.filter { !it.readOnly && it.dataId != null }
        var emails = editableEmails.map { DraftEmail(it.address, it.dataId, it.rawContactId, it.source) }
        if (addEmail != null) {
            require(d.emails.none { it.equals(addEmail, ignoreCase = true) }) { "${d.name} already has $addEmail" }
            emails = emails + DraftEmail(addEmail)
        }
        val parts = listOfNotNull(
            newName?.let { "rename to $it" },
            addPhone?.let { "add $it" },
            removePhone?.let { "remove $it" },
            addEmail?.let { "add $it" },
        )
        val draft = ContactDraft(
            id = d.id, rawContactId = raw, name = newName ?: d.name,
            phones = phones, emails = emails, groupIds = mainGroups(raw), account = d.account, photo = null,
            originalPhones = d.phones, originalEmails = d.emailRows,
            keepName = newName == null,
        )
        return Edit(draft, "Change ${d.name}: ${parts.joinToString(", ")}?")
    }

    private val editContact = AgentTool(
        name = "edit_contact",
        title = "Edit a contact",
        description = "Changes a contact found with search_contacts: rename it, add or remove a phone number, or add " +
            "an email. The user must confirm on the phone. Numbers kept by apps like WhatsApp can't be changed. Returns the " +
            "contact's id afterwards, which can differ from the one passed in; use the returned id from then on.",
        inputSchema = schema {
            integer("id", "Contact id from search_contacts", required = true, min = 1)
            string("name", "New full name")
            string("add_phone", "Phone number to add")
            string("remove_phone", "Phone number to remove")
            string("add_email", "Email address to add")
        },
        readOnly = false,
        confirm = { args -> planEdit(args).summary },
    ) { args ->
        need(Manifest.permission.WRITE_CONTACTS, "change contacts")
        val edit = planEdit(args)
        val repo = ContactsRepo(this)
        if (!repo.save(edit.draft)) return@AgentTool ToolResult.error("Contacts couldn't save the change.")
        // Read the contact back where it is now: Android can give it a new id after an edit.
        val oldId = edit.draft.id ?: -1
        val nowId = edit.draft.rawContactId?.let { repo.contactIdOfRaw(it) } ?: oldId
        val after = repo.detail(nowId)
        val addPhone = args.optString("add_phone").trim().takeIf { it.isNotEmpty() }?.let { cleanNumber(it) }
        if (after == null || !repo.isShown(nowId) || (addPhone != null && after.phones.none { sameNumber(it.number, addPhone) })) {
            return@AgentTool ToolResult.error(
                "The change was written, but it doesn't show on the contact in the list. Search again and check the contact before trying again.",
            )
        }
        val out = JSONObject().put("saved", true).put("id", nowId).put("name", after.name)
        if (nowId != oldId) out.put("previousId", oldId).put("idNote", "This contact's id changed; use the new id from now on.")
        if (!edit.draft.keepName && after.name != edit.draft.name) {
            out.put("note", "Saved the name ${edit.draft.name}, but the phone still shows ${after.name}, taken from a linked account.")
        }
        ToolResult.json(out)
    }

    // ---------- WhatsApp ----------

    /** A number WhatsApp's link understands: digits with the country code. */
    private fun whatsAppDigits(raw: String): String {
        val n = cleanNumber(raw)
        if (n.startsWith("+")) return digits(n)
        val tm = getSystemService(TelephonyManager::class.java)
        val iso = (tm?.networkCountryIso?.takeIf { it.isNotBlank() } ?: tm?.simCountryIso ?: "").uppercase()
        val e164 = if (iso.isNotEmpty()) PhoneNumberUtils.formatNumberToE164(n, iso) else null
        return digits(e164 ?: n)
    }

    private val openWhatsApp = AgentTool(
        name = "open_whatsapp_chat",
        title = "Open a WhatsApp chat",
        description = "Puts a notification on the phone that opens a WhatsApp chat with a number, with optional text " +
            "typed in for the user to send. Nothing is sent: the user taps the notification, then Send in WhatsApp.",
        inputSchema = schema {
            string("number", "Phone number, as listed for the contact", required = true)
            string("text", "Message to type in, for the user to send")
        },
        readOnly = false,
    ) { args ->
        val waDigits = whatsAppDigits(args.optString("number"))
        val text = args.optString("text").trim().take(1000)
        val url = "https://wa.me/$waDigits" + if (text.isNotEmpty()) "?text=" + Uri.encode(text) else ""
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val app = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
            try { packageManager.getPackageInfo(it, 0); true } catch (_: PackageManager.NameNotFoundException) { false }
        }
        if (app != null) intent.setPackage(app)
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) {
            return@AgentTool ToolResult.error("Contacts' notifications are off, so it can't show the WhatsApp shortcut.")
        }
        nm.createNotificationChannel(NotificationChannel(CH_AGENT, "Agent actions", NotificationManager.IMPORTANCE_HIGH))
        val name = ContactsRepo(this).lookup(args.optString("number"))?.name
        val who = name ?: "+$waDigits"
        val pi = PendingIntent.getActivity(this, waDigits.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, CH_AGENT)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle("Open WhatsApp chat with $who")
            .setContentText(if (text.isNotEmpty()) "Message ready to send: $text" else "Tap to open the chat")
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (text.isNotEmpty()) "Message ready to send: $text" else "Tap to open the chat"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(7000 + (waDigits.hashCode() and 0xfff), n)
        ToolResult.json(JSONObject()
            .put("shown", true)
            .put("chatWith", who)
            .put("whatsAppInstalled", app != null)
            .put("note", "The user taps the notification on the phone to open the chat; nothing is sent until they tap Send in WhatsApp."))
    }

    private val missedCalls = AgentTool(
        name = "missed_calls",
        title = "Missed calls",
        description = "Missed and rejected calls in the last N hours, grouped by number: name, how many times, the " +
            "last one (UTC), and whether the user has since called them or answered a call from them.",
        inputSchema = schema { integer("hours", "How far back to look, in hours (default 24, at most 720)", min = 1, max = 720) },
    ) { args ->
        need(Manifest.permission.READ_CALL_LOG, "read the call log")
        val hours = args.optInt("hours", 24).coerceIn(1, 720)
        val since = System.currentTimeMillis() - hours * 3_600_000L
        val calls = CallLogRepo(this).load(2000).filter { it.date >= since }
        class Group(val number: String, var name: String?, var count: Int, var last: Long)
        val groups = LinkedHashMap<String, Group>()
        calls.filter { it.type == CallLog.Calls.MISSED_TYPE || it.type == CallLog.Calls.REJECTED_TYPE }.forEach { c ->
            val key = PhoneUtil.key(c.number).ifEmpty { c.number }
            val g = groups.getOrPut(key) { Group(c.number, c.cachedName, 0, c.date) }
            g.count++
            if (c.date > g.last) g.last = c.date
            if (g.name == null) g.name = c.cachedName
        }
        val list = JSONArray()
        groups.values.sortedByDescending { it.last }.forEach { g ->
            val reached = calls.any { c ->
                c.date > g.last && sameNumber(c.number, g.number) &&
                    (c.type == CallLog.Calls.OUTGOING_TYPE || (c.type == CallLog.Calls.INCOMING_TYPE && c.durationSec > 0))
            }
            list.put(JSONObject()
                .put("number", g.number)
                .put("name", g.name ?: JSONObject.NULL)
                .put("times", g.count)
                .put("last", Instant.ofEpochMilli(g.last).toString())
                .put("talkedSince", reached))
        }
        ToolResult.json(JSONObject().put("hours", hours).put("missed", list).put("total", groups.values.sumOf { it.count }))
    }

    private val sendSms = AgentTool(
        name = "send_sms",
        title = "Send a text",
        description = "Sends an SMS from this phone to a number, at once, without asking on the phone (get the user's " +
            "OK first: it can't be taken back). If Contacts isn't allowed to send texts, it shows a notification " +
            "that opens the messaging app with the text ready instead, and nothing is sent.",
        inputSchema = schema {
            string("number", "Phone number to text, as listed for the contact", required = true)
            string("text", "The message", required = true)
        },
        readOnly = false,
    ) { args ->
        val n = cleanNumber(args.optString("number"))
        val text = args.optString("text").trim()
        require(text.isNotEmpty()) { "text is empty" }
        require(text.length <= 1600) { "text is too long (1600 characters at most)" }
        val name = ContactsRepo(this).lookup(n)?.name
        if (checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
            @Suppress("DEPRECATION")
            val sms = if (android.os.Build.VERSION.SDK_INT >= 31) getSystemService(android.telephony.SmsManager::class.java)
                else android.telephony.SmsManager.getDefault()
            sms.sendMultipartTextMessage(n, null, sms.divideMessage(text), null, null)
            return@AgentTool ToolResult.json(JSONObject().put("sent", true).put("to", n).put("name", name ?: JSONObject.NULL)
                .put("note", "Handed to the phone to send; delivery isn't confirmed."))
        }
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) {
            return@AgentTool ToolResult.error("Contacts isn't allowed to send texts and its notifications are off, so nothing was sent.")
        }
        nm.createNotificationChannel(NotificationChannel(CH_AGENT, "Agent actions", NotificationManager.IMPORTANCE_HIGH))
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(n))).putExtra("sms_body", text)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(this, n.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(7500 + (n.hashCode() and 0xfff), NotificationCompat.Builder(this, CH_AGENT)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle("Text ${name ?: n}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build())
        ToolResult.json(JSONObject().put("sent", false).put("shown", true)
            .put("note", "Contacts isn't allowed to send texts (Settings > AI agents > Allow texting), so the user taps the notification and then Send."))
    }

    private val remindToCallBack = AgentTool(
        name = "remind_to_call_back",
        title = "Remind me to call back",
        description = "Sets a reminder on the phone to call a number back: after some minutes, a notification says who " +
            "to call, and tapping it opens the dialer. It may come a few minutes late, and is lost if the phone restarts.",
        inputSchema = schema {
            string("number", "Phone number to call back", required = true)
            integer("in_minutes", "Minutes from now (default 60)", min = 1, max = 10080)
            string("note", "A few words shown on the reminder, such as what it's about")
        },
        readOnly = false,
    ) { args ->
        val n = cleanNumber(args.optString("number"))
        val minutes = args.optInt("in_minutes", 60).coerceIn(1, 10080)
        val at = System.currentTimeMillis() + minutes * 60_000L
        val who = ContactsRepo(this).lookup(n)?.name ?: n
        if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            return@AgentTool ToolResult.error("Contacts' notifications are off, so a reminder wouldn't show.")
        }
        CallBackReminder.schedule(this, n, who, args.optString("note").trim().take(200).ifEmpty { null }, at)
        ToolResult.json(JSONObject().put("reminder", "Call back $who").put("at", Instant.ofEpochMilli(at).toString()))
    }

    private val blockNumber = AgentTool(
        name = "block_number",
        title = "Block a number",
        description = "Blocks calls and texts from a number on this phone, at once, without asking on the phone (get " +
            "the user's OK first). Needs Contacts to be the default phone app. The user can unblock it in the phone's " +
            "blocked numbers list.",
        inputSchema = schema { string("number", "Phone number to block", required = true) },
        readOnly = false,
    ) { args ->
        val n = cleanNumber(args.optString("number"))
        if (!android.provider.BlockedNumberContract.canCurrentUserBlockNumbers(this)) {
            return@AgentTool ToolResult.error("Contacts can block numbers only while it's the default phone app.")
        }
        val values = android.content.ContentValues().apply {
            put(android.provider.BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, n)
        }
        try {
            contentResolver.insert(android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI, values)
        } catch (e: SecurityException) {
            return@AgentTool ToolResult.error("Contacts can block numbers only while it's the default phone app.")
        }
        val name = ContactsRepo(this).lookup(n)?.name
        ToolResult.json(JSONObject().put("blocked", n).put("name", name ?: JSONObject.NULL))
    }
}
