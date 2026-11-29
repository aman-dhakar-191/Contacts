package io.github.amandhakar.contacts.util

/**
 * The name to put in the Name field when a number that is not in the contacts is added as a new contact.
 * Uses the same sources, in the same order, as the name shown in Recents: the name Android kept in the call log
 * for that number (newest call first), then the caller-ID name this app remembered (only when that setting is on).
 * A carrier warning written into the name ("Vi Alert: Spam REENA PATEL") is left out, and a "name" that is only
 * the number itself is ignored. Null when nothing is known, so the field stays empty.
 */
object SuggestedName {
    fun pick(callLogNames: List<String?>, remembered: String?): String? =
        (callLogNames.asSequence() + sequenceOf(remembered))
            .mapNotNull { clean(it) }
            .firstOrNull()

    private fun clean(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val name = CallerLabels.parse(raw).name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // Only digits and phone punctuation: that is a number (often this one), not a name.
        if (name.all { it.isDigit() || it in "+-() ." }) return null
        return name
    }
}
