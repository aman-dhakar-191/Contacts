package io.github.amandhakar.contacts

import io.github.amandhakar.contacts.data.DraftPhone
import io.github.amandhakar.contacts.data.PhoneDedupe
import io.github.amandhakar.contacts.data.PhoneEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneDedupeTest {
    // The contact from the bug report: two numbers held 8 times across linked accounts and formats.
    private val linked = listOf(
        PhoneEntry("+918690628702", "Mobile", rawContactId = 1),
        PhoneEntry("+919660617067", "Work", rawContactId = 1),
        PhoneEntry("869-062-8702", "Home", rawContactId = 2),
        PhoneEntry("869-062-8702", "Mobile", rawContactId = 2),
        PhoneEntry("8690628702", "Mobile", rawContactId = 3),
        PhoneEntry("9660617067", "Work", rawContactId = 3),
        PhoneEntry("86906 28702", "Mobile", rawContactId = 4),
        PhoneEntry("+91 96606 17067", "Work", rawContactId = 4),
    )

    @Test fun sameNumberInEveryFormatIsShownOnce() {
        val groups = PhoneDedupe.collapse(linked)
        assertEquals(listOf("+918690628702", "+91 96606 17067"), groups.map { it.number })
        assertEquals("Mobile, Home", groups[0].label)
        assertEquals("Work", groups[1].label)
        assertEquals(5, groups[0].entries.size)
    }

    @Test fun differentNumbersStaySeparate() {
        val groups = PhoneDedupe.collapse(listOf(PhoneEntry("+918690628702", "Mobile"), PhoneEntry("+918690628703", "Mobile")))
        assertEquals(2, groups.size)
    }

    @Test fun shortCodesCompareWhole() {
        val groups = PhoneDedupe.collapse(listOf(PhoneEntry("121", "Other"), PhoneEntry("1121", "Other"), PhoneEntry("121", "Work")))
        assertEquals(listOf("121", "1121"), groups.map { it.number })
    }

    @Test fun removeDuplicatesKeepsTheMainAccountsCopy() {
        val rows = linked.map { DraftPhone(it.type, it.number, rawContactId = it.rawContactId) }
        val drop = PhoneDedupe.duplicateIndexes(rows, { it.number }, { it.rawContactId }, keepRawId = 1L)
        val kept = rows.filterIndexed { i, _ -> i !in drop }
        assertEquals(listOf("+918690628702", "+919660617067"), kept.map { it.number })
    }

    @Test fun removeDuplicatesWithoutMainCopyPrefersInternationalSpelling() {
        val rows = listOf(DraftPhone(2, "8690628702", rawContactId = 3), DraftPhone(2, "+91 86906 28702", rawContactId = 4))
        assertEquals(listOf(0), PhoneDedupe.duplicateIndexes(rows, { it.number }, { it.rawContactId }, keepRawId = 1L))
    }

    @Test fun nothingToRemoveWhenEveryNumberIsDifferent() {
        val rows = listOf(DraftPhone(2, "+918690628702"), DraftPhone(2, "+919660617067"), DraftPhone(2, ""), DraftPhone(2, ""))
        assertEquals(emptyList<Int>(), PhoneDedupe.duplicateIndexes(rows, { it.number }, { it.rawContactId }, keepRawId = null))
    }

    @Test fun duplicateEmailsIgnoreCase() {
        val rows = listOf("a@x.com" to 2L, "A@X.com" to 1L, "b@x.com" to 1L)
        assertEquals(listOf(0), PhoneDedupe.duplicateEmailIndexes(rows, { it.first }, { it.second }, keepRawId = 1L))
    }
}
