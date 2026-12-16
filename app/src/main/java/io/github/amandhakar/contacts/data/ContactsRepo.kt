package io.github.amandhakar.contacts.data

import android.accounts.AccountManager
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.GroupMembership
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Groups
import android.provider.ContactsContract.PhoneLookup
import android.provider.ContactsContract.RawContacts
import io.github.amandhakar.contacts.util.PhoneUtil
import io.github.amandhakar.contacts.util.VCard
import java.io.OutputStream

/**
 * Uses the phone's own contacts database, so contacts are shared with every other app and
 * the Google account sync keeps them backed up. Nothing is copied into a private database.
 */
class ContactsRepo(private val ctx: Context) {
    private val cr get() = ctx.contentResolver

    /** Every contact on the phone, ignoring the account filter. */
    fun countAll(): Int = try {
        cr.query(Contacts.CONTENT_URI, arrayOf(Contacts._ID), null, null, null)?.use { it.count } ?: 0
    } catch (_: SecurityException) {
        0
    }

    /** Contacts that have a raw contact in a shown account, or null when nothing is hidden. */
    private fun visibleIds(): Set<Long>? {
        val hidden = Prefs(ctx).hiddenAccounts
        if (hidden.isEmpty()) return null
        val rows = ArrayList<Triple<Long, String?, String?>>()
        try {
            cr.query(
                RawContacts.CONTENT_URI, arrayOf(RawContacts.CONTACT_ID, RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE),
                "${RawContacts.DELETED}=0", null, null,
            )?.use { c -> while (c.moveToNext()) rows += Triple(c.getLong(0), c.getString(1), c.getString(2)) }
        } catch (_: SecurityException) {
        }
        return AccountInfo.visibleContactIds(rows, hidden)
    }

    fun contacts(): List<ContactSummary> {
        val out = ArrayList<ContactSummary>()
        try {
            cr.query(
                Contacts.CONTENT_URI,
                arrayOf(Contacts._ID, Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY, Contacts.PHOTO_THUMBNAIL_URI, Contacts.STARRED),
                null, null, "${Contacts.SORT_KEY_PRIMARY} COLLATE LOCALIZED ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    out += ContactSummary(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3), c.getInt(4) == 1)
                }
            }
        } catch (_: SecurityException) {
        }
        val visible = visibleIds() ?: return out
        return out.filter { it.id in visible }
    }

    /** contactId -> phone numbers, for every shown contact. */
    fun allPhones(): Map<Long, List<PhoneEntry>> {
        val out = HashMap<Long, MutableList<PhoneEntry>>()
        try {
            cr.query(
                Phone.CONTENT_URI,
                arrayOf(Phone.CONTACT_ID, Phone.NUMBER, Phone.TYPE, Phone.LABEL),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val type = c.getInt(2)
                    val label = Phone.getTypeLabel(ctx.resources, type, c.getString(3)).toString()
                    out.getOrPut(c.getLong(0)) { ArrayList() } += PhoneEntry(c.getString(1) ?: "", label, type)
                }
            }
        } catch (_: SecurityException) {
        }
        val visible = visibleIds() ?: return out
        return out.filterKeys { it in visible }
    }

    /** group id -> contact ids. */
    fun groupMembers(groupId: Long): Set<Long> {
        val out = HashSet<Long>()
        try {
            cr.query(
                Data.CONTENT_URI, arrayOf(Data.CONTACT_ID),
                "${Data.MIMETYPE}=? AND ${GroupMembership.GROUP_ROW_ID}=?",
                arrayOf(GroupMembership.CONTENT_ITEM_TYPE, groupId.toString()), null,
            )?.use { c -> while (c.moveToNext()) out += c.getLong(0) }
        } catch (_: SecurityException) {
        }
        return out
    }

    fun groups(): List<GroupInfo> {
        val out = ArrayList<GroupInfo>()
        try {
            cr.query(
                Groups.CONTENT_URI,
                arrayOf(Groups._ID, Groups.TITLE, Groups.ACCOUNT_NAME, Groups.ACCOUNT_TYPE),
                "${Groups.DELETED}=0 AND ${Groups.GROUP_VISIBLE}=1", null, "${Groups.TITLE} COLLATE LOCALIZED ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val title = c.getString(1) ?: continue
                    out += GroupInfo(c.getLong(0), title, c.getString(2), c.getString(3))
                }
            }
        } catch (_: SecurityException) {
        }
        val hidden = Prefs(ctx).hiddenAccounts
        return if (hidden.isEmpty()) out else out.filter { AccountInfo.keyOf(it.accountName, it.accountType) !in hidden }
    }

    fun createGroup(title: String, account: AccountInfo?): Boolean = try {
        val v = ContentValues().apply {
            put(Groups.TITLE, title)
            put(Groups.GROUP_VISIBLE, 1)
            put(Groups.ACCOUNT_NAME, account?.name)
            put(Groups.ACCOUNT_TYPE, account?.type)
        }
        cr.insert(Groups.CONTENT_URI, v) != null
    } catch (_: Exception) {
        false
    }

    fun accounts(): List<AccountInfo> {
        val counts = LinkedHashMap<Pair<String?, String?>, Int>()
        try {
            cr.query(
                RawContacts.CONTENT_URI, arrayOf(RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE),
                "${RawContacts.DELETED}=0", null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val k = c.getString(0) to c.getString(1)
                    counts[k] = (counts[k] ?: 0) + 1
                }
            }
        } catch (_: SecurityException) {
        }
        return counts.map { (k, n) -> AccountInfo(k.first, k.second, n) }
            .sortedWith(compareByDescending<AccountInfo> { it.isGoogle }.thenBy { it.name ?: "" })
    }

    fun detail(id: Long): ContactDetail? {
        var lookup = ""
        var name = ""
        var photo: String? = null
        var starred = false
        var found = false
        cr.query(
            ContentUris.withAppendedId(Contacts.CONTENT_URI, id),
            arrayOf(Contacts.LOOKUP_KEY, Contacts.DISPLAY_NAME_PRIMARY, Contacts.PHOTO_URI, Contacts.STARRED),
            null, null, null,
        )?.use { c ->
            if (c.moveToFirst()) {
                found = true
                lookup = c.getString(0) ?: ""; name = c.getString(1) ?: ""; photo = c.getString(2); starred = c.getInt(3) == 1
            }
        }
        if (!found) return null

        // Every linked raw contact, so each number can say which account holds it and whether it can be edited.
        val sources = LinkedHashMap<Long, RawSource>()
        val readOnlyTypes = readOnlyAccountTypes()
        cr.query(
            RawContacts.CONTENT_URI,
            arrayOf(RawContacts._ID, RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE, RawContacts.RAW_CONTACT_IS_READ_ONLY),
            "${RawContacts.CONTACT_ID}=? AND ${RawContacts.DELETED}=0", arrayOf(id.toString()), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val acc = AccountInfo(c.getString(1), c.getString(2))
                val ro = c.getInt(3) == 1 || (acc.type != null && acc.type in readOnlyTypes)
                sources[c.getLong(0)] = RawSource(c.getLong(0), acc, accountLabel(acc), ro)
            }
        }

        val phones = ArrayList<PhoneEntry>()
        val emailRows = ArrayList<EmailEntry>()
        val groups = HashSet<Long>()
        cr.query(
            Data.CONTENT_URI, arrayOf(Data.MIMETYPE, Data.DATA1, Data.DATA2, Data.DATA3, Data._ID, Data.RAW_CONTACT_ID),
            "${Data.CONTACT_ID}=?", arrayOf(id.toString()), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val v = c.getString(1) ?: continue
                val rawId = c.getLong(5)
                val src = sources[rawId]
                if (src == null && sources.isNotEmpty()) continue // a raw contact that is being deleted
                when (c.getString(0)) {
                    Phone.CONTENT_ITEM_TYPE -> {
                        val type = c.getInt(2)
                        phones += PhoneEntry(
                            v, Phone.getTypeLabel(ctx.resources, type, c.getString(3)).toString(), type,
                            dataId = c.getLong(4), rawContactId = rawId, readOnly = src?.readOnly ?: false, source = src?.label,
                        )
                    }
                    Email.CONTENT_ITEM_TYPE -> emailRows += EmailEntry(v, c.getLong(4), rawId, src?.readOnly ?: false, src?.label)
                    GroupMembership.CONTENT_ITEM_TYPE -> v.toLongOrNull()?.let { groups += it }
                }
            }
        }
        // The copy that the editor writes name, labels and new numbers to: Google first, then any editable one.
        val main = sources.values.filter { !it.readOnly }.let { w -> w.firstOrNull { it.account.isGoogle } ?: w.firstOrNull() }
            ?: sources.values.firstOrNull()
        return ContactDetail(
            id, lookup, name, photo, starred, phones, emailRows.map { it.address }.distinctBy { it.lowercase() }, groups,
            main?.id, main?.account, emailRows, sources.values.toList(),
        )
    }

    /** Account types whose contacts only their own app can change (WhatsApp, Telegram, Signal and the like). */
    private fun readOnlyAccountTypes(): Set<String> = try {
        ContentResolver.getSyncAdapterTypes()
            .filter { it.authority == ContactsContract.AUTHORITY }
            .groupBy { it.accountType }
            .filterValues { adapters -> adapters.none { it.supportsUploading() } }
            .keys
    } catch (_: Exception) {
        emptySet()
    }

    /** "Google · name@gmail.com", "WhatsApp", "Phone". */
    private fun accountLabel(a: AccountInfo): String {
        if (a.type == null) return "Phone"
        val app = try {
            AccountManager.get(ctx).authenticatorTypes.firstOrNull { it.type == a.type }?.let { d ->
                ctx.packageManager.getResourcesForApplication(d.packageName).getString(d.labelId)
            }
        } catch (_: Exception) {
            null
        }
        val name = a.name?.takeIf { n -> app == null || !n.equals(app, ignoreCase = true) }
        return listOfNotNull(app ?: if (name == null) a.type else null, name).joinToString(" · ")
    }

    /** Every contact number in one query, over every account: last-10-digits key -> (contact id, name). */
    fun numberDirectory(): Map<String, Pair<Long, String>> {
        val out = HashMap<String, Pair<Long, String>>()
        try {
            cr.query(Phone.CONTENT_URI, arrayOf(Phone.CONTACT_ID, Phone.NUMBER, Phone.DISPLAY_NAME), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val key = PhoneUtil.key(c.getString(1) ?: continue)
                    if (key.isNotEmpty()) out.putIfAbsent(key, c.getLong(0) to (c.getString(2) ?: ""))
                }
            }
        } catch (_: SecurityException) {
        }
        return out
    }

    fun lookup(number: String): CallerInfo? {
        if (number.isBlank()) return null
        return try {
            cr.query(
                Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(PhoneLookup._ID, PhoneLookup.DISPLAY_NAME, PhoneLookup.PHOTO_THUMBNAIL_URI),
                null, null, null,
            )?.use { c -> if (c.moveToFirst()) CallerInfo(c.getLong(0), c.getString(1) ?: number, c.getString(2)) else null }
        } catch (_: Exception) {
            null
        }
    }

    fun setStarred(id: Long, starred: Boolean) {
        val v = ContentValues().apply { put(Contacts.STARRED, if (starred) 1 else 0) }
        cr.update(ContentUris.withAppendedId(Contacts.CONTENT_URI, id), v, null, null)
    }

    fun delete(lookupKey: String) {
        cr.delete(Uri.withAppendedPath(Contacts.CONTENT_LOOKUP_URI, lookupKey), null, null)
    }

    /** True when the contact list shows this contact (it isn't only in a hidden account). */
    fun isShown(id: Long): Boolean = visibleIds()?.contains(id) ?: true

    /** The contact a raw contact belongs to now. Android can move it to a new contact id after an edit. */
    fun contactIdOfRaw(rawId: Long): Long? = cr.query(
        ContentUris.withAppendedId(RawContacts.CONTENT_URI, rawId), arrayOf(RawContacts.CONTACT_ID), null, null, null,
    )?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    fun save(d: ContactDraft): Boolean {
        val ops = ArrayList<ContentProviderOperation>()
        val isNew = d.id == null || d.rawContactId == null
        // A new name can stop Android from seeing the linked copies (such as WhatsApp's) as the same person, which
        // splits the contact and gives it a new id. Pin the copies together first.
        if (!isNew && !d.keepName) merge(listOf(d.id!!))
        fun dataInsert(): ContentProviderOperation.Builder {
            val b = ContentProviderOperation.newInsert(Data.CONTENT_URI)
            return if (isNew) b.withValueBackReference(Data.RAW_CONTACT_ID, 0) else b.withValue(Data.RAW_CONTACT_ID, d.rawContactId)
        }
        fun dataRow(dataId: Long) = ContentUris.withAppendedId(Data.CONTENT_URI, dataId)
        if (isNew) {
            ops += ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                .withValue(RawContacts.ACCOUNT_TYPE, d.account?.type)
                .withValue(RawContacts.ACCOUNT_NAME, d.account?.name)
                .build()
        } else {
            // Name, labels and photo live on the main copy. Phones and emails are changed row by row below, so
            // numbers kept in other linked accounts are never copied into this one.
            val mimes = mutableListOf(GroupMembership.CONTENT_ITEM_TYPE)
            if (!d.keepName) mimes += StructuredName.CONTENT_ITEM_TYPE
            if (d.photo != null || d.removePhoto) mimes += Photo.CONTENT_ITEM_TYPE
            ops += ContentProviderOperation.newDelete(Data.CONTENT_URI)
                .withSelection(
                    "${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE} IN (${mimes.joinToString(",") { "?" }})",
                    arrayOf(d.rawContactId.toString()) + mimes.toTypedArray(),
                ).build()
        }
        if (isNew || !d.keepName) {
            // Super primary, so the name typed here is the one shown even when a linked account (such as WhatsApp)
            // has its own name for the person.
            ops += dataInsert().withValue(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                .withValue(StructuredName.DISPLAY_NAME, d.name)
                .withValue(Data.IS_PRIMARY, 1).withValue(Data.IS_SUPER_PRIMARY, 1).build()
        }

        // Phones. Only rows the editor loaded as editable can be changed or deleted.
        val origPhones = d.originalPhones.filter { !it.readOnly && it.dataId != null }.associateBy { it.dataId!! }
        val keptPhones = d.phones.mapNotNull { p -> p.dataId?.takeIf { p.number.isNotBlank() } }.toSet()
        for (id in origPhones.keys - keptPhones) {
            ops += ContentProviderOperation.newDelete(dataRow(id))
                .withSelection("${Data.MIMETYPE}=?", arrayOf(Phone.CONTENT_ITEM_TYPE)).build()
        }
        for (p in d.phones.filter { it.number.isNotBlank() }) {
            val orig = p.dataId?.let { origPhones[it] }
            when {
                p.dataId == null || isNew -> ops += dataInsert().withValue(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                    .withValue(Phone.NUMBER, p.number.trim()).withValue(Phone.TYPE, p.type).build()
                orig != null && orig.number != p.number.trim() -> ops += ContentProviderOperation.newUpdate(dataRow(orig.dataId!!))
                    .withSelection("${Data.MIMETYPE}=?", arrayOf(Phone.CONTENT_ITEM_TYPE))
                    .withValue(Phone.NUMBER, p.number.trim()).build()
            }
        }

        // Emails, the same way.
        val origEmails = d.originalEmails.filter { !it.readOnly && it.dataId != null }.associateBy { it.dataId!! }
        val keptEmails = d.emails.mapNotNull { e -> e.dataId?.takeIf { e.address.isNotBlank() } }.toSet()
        for (id in origEmails.keys - keptEmails) {
            ops += ContentProviderOperation.newDelete(dataRow(id))
                .withSelection("${Data.MIMETYPE}=?", arrayOf(Email.CONTENT_ITEM_TYPE)).build()
        }
        for (e in d.emails.filter { it.address.isNotBlank() }) {
            val orig = e.dataId?.let { origEmails[it] }
            when {
                e.dataId == null || isNew -> ops += dataInsert().withValue(Data.MIMETYPE, Email.CONTENT_ITEM_TYPE)
                    .withValue(Email.ADDRESS, e.address.trim()).withValue(Email.TYPE, Email.TYPE_HOME).build()
                orig != null && orig.address != e.address.trim() -> ops += ContentProviderOperation.newUpdate(dataRow(orig.dataId!!))
                    .withSelection("${Data.MIMETYPE}=?", arrayOf(Email.CONTENT_ITEM_TYPE))
                    .withValue(Email.ADDRESS, e.address.trim()).build()
            }
        }

        for (g in d.groupIds) {
            ops += dataInsert().withValue(Data.MIMETYPE, GroupMembership.CONTENT_ITEM_TYPE)
                .withValue(GroupMembership.GROUP_ROW_ID, g).build()
        }
        if (d.photo != null) {
            ops += dataInsert().withValue(Data.MIMETYPE, Photo.CONTENT_ITEM_TYPE).withValue(Photo.PHOTO, d.photo).build()
        }
        return try {
            cr.applyBatch(ContactsContract.AUTHORITY, ops)
            true
        } catch (e: Exception) {
            io.github.amandhakar.contacts.util.Telemetry.nonFatal("save_contact", e)
            false
        }
    }

    // ---------- duplicates ----------

    /** Groups of contacts that share a phone number or the same name. */
    fun duplicates(): List<List<ContactSummary>> {
        val all = contacts()
        val phones = allPhones()
        val parent = HashMap<Long, Long>()
        fun find(x: Long): Long {
            var r = x
            while (parent[r] != null && parent[r] != r) r = parent[r]!!
            parent[x] = r
            return r
        }
        fun union(a: Long, b: Long) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }
        all.forEach { parent[it.id] = it.id }
        val byKey = HashMap<String, Long>()
        for (c in all) {
            val keys = ArrayList<String>()
            val n = c.name.trim().lowercase()
            if (n.isNotEmpty() && n.any { it.isLetter() }) keys += "n:$n"
            phones[c.id]?.forEach { p -> PhoneUtil.key(p.number).takeIf { it.length >= 7 }?.let { keys += "p:$it" } }
            for (k in keys) {
                val seen = byKey[k]
                if (seen == null) byKey[k] = c.id else union(c.id, seen)
            }
        }
        return all.groupBy { find(it.id) }.values.filter { it.size > 1 }
    }

    fun merge(contactIds: List<Long>): Boolean {
        val raws = ArrayList<Long>()
        for (id in contactIds) {
            cr.query(
                RawContacts.CONTENT_URI, arrayOf(RawContacts._ID),
                "${RawContacts.CONTACT_ID}=? AND ${RawContacts.DELETED}=0", arrayOf(id.toString()), null,
            )?.use { c -> while (c.moveToNext()) raws += c.getLong(0) }
        }
        if (raws.size < 2) return false
        return try {
            for (other in raws.drop(1)) {
                val v = ContentValues().apply {
                    put(ContactsContract.AggregationExceptions.TYPE, ContactsContract.AggregationExceptions.TYPE_KEEP_TOGETHER)
                    put(ContactsContract.AggregationExceptions.RAW_CONTACT_ID1, raws[0])
                    put(ContactsContract.AggregationExceptions.RAW_CONTACT_ID2, other)
                }
                cr.update(ContactsContract.AggregationExceptions.CONTENT_URI, v, null, null)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    // ---------- vCard ----------

    fun exportVcf(lookupKeys: List<String>, out: OutputStream): Boolean {
        if (lookupKeys.isEmpty()) return false
        return try {
            val uri = Uri.withAppendedPath(Contacts.CONTENT_MULTI_VCARD_URI, Uri.encode(lookupKeys.joinToString(":")))
            cr.openInputStream(uri)?.use { it.copyTo(out) } != null
        } catch (_: Exception) {
            false
        }
    }

    /** Returns how many contacts were added. */
    fun importVcf(text: String, account: AccountInfo?): Int {
        var n = 0
        for (c in VCard.parse(text)) {
            val ok = save(
                ContactDraft(
                    id = null, rawContactId = null, name = c.name,
                    phones = c.phones.map { DraftPhone(Phone.TYPE_MOBILE, it) }, emails = c.emails.map { DraftEmail(it) },
                    groupIds = emptySet(), account = account, photo = null,
                ),
            )
            if (ok) n++
        }
        return n
    }
}
