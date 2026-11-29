package io.github.amandhakar.contacts.data

import io.github.amandhakar.contacts.util.PhoneUtil

/**
 * The same number often comes back several times for one contact: once per linked account, and in different
 * formats ("+918690628702", "86906 28702", "869-062-8702"). These helpers treat those as one number.
 */
object PhoneDedupe {
    /** Numbers with the same key are the same number. Short codes compare on all their digits. */
    fun key(number: String): String {
        val d = PhoneUtil.digits(number)
        return if (d.length >= 7) PhoneUtil.key(number) else number.trim()
    }

    data class Group(val number: String, val label: String, val entries: List<PhoneEntry>)

    /** One group per distinct number, in the order the numbers first appear. */
    fun collapse(phones: List<PhoneEntry>): List<Group> =
        phones.filter { it.number.isNotBlank() }.groupBy { key(it.number) }.values.map { same ->
            Group(best(same.map { it.number }), same.map { it.label }.filter { it.isNotBlank() }.distinct().joinToString(", "), same)
        }

    /** The most readable spelling: international first, then the one with spacing. */
    fun best(numbers: List<String>): String =
        numbers.maxWith(compareBy<String> { it.trim().startsWith("+") }.thenBy { s -> s.count { it == ' ' } }.thenByDescending { numbers.indexOf(it) })

    /**
     * Which editor rows to drop so each number is kept once. Rows from [keepRawId] win, then international
     * spellings. Returns the indexes to remove, in [rows] order.
     */
    fun <T> duplicateIndexes(rows: List<T>, number: (T) -> String, rawId: (T) -> Long?, keepRawId: Long?): List<Int> {
        val drop = ArrayList<Int>()
        rows.indices.filter { number(rows[it]).isNotBlank() }.groupBy { key(number(rows[it])) }.values.forEach { idx ->
            if (idx.size < 2) return@forEach
            val keep = idx.maxWith(
                compareBy<Int> { rawId(rows[it]) == keepRawId && keepRawId != null }
                    .thenBy { number(rows[it]).trim().startsWith("+") }
                    .thenByDescending { it },
            )
            drop += idx.filter { it != keep }
        }
        return drop.sorted()
    }

    /** Same idea for emails: one row per address, ignoring case. */
    fun <T> duplicateEmailIndexes(rows: List<T>, address: (T) -> String, rawId: (T) -> Long?, keepRawId: Long?): List<Int> {
        val drop = ArrayList<Int>()
        rows.indices.filter { address(rows[it]).isNotBlank() }.groupBy { address(rows[it]).trim().lowercase() }.values.forEach { idx ->
            if (idx.size < 2) return@forEach
            val keep = idx.firstOrNull { rawId(rows[it]) == keepRawId && keepRawId != null } ?: idx.first()
            drop += idx.filter { it != keep }
        }
        return drop.sorted()
    }
}
