package io.github.amandhakar.contacts

import io.github.amandhakar.contacts.util.SuggestedName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SuggestedNameTest {
    @Test fun usesRememberedNameWhenCallLogHasNone() {
        assertEquals("Reena Patel", SuggestedName.pick(listOf(null, ""), "Reena Patel"))
    }

    @Test fun prefersNewestCallLogName() {
        assertEquals("Raj Kumar", SuggestedName.pick(listOf(" ", "Raj Kumar", "Old Name"), "Remembered"))
    }

    @Test fun dropsCarrierWarning() {
        assertEquals("REENA PATEL", SuggestedName.pick(emptyList(), "Vi Alert: Spam REENA PATEL"))
    }

    @Test fun warningOnlyGivesNothing() {
        assertNull(SuggestedName.pick(emptyList(), "Vi Alert: Spam"))
    }

    @Test fun ignoresNameThatIsJustTheNumber() {
        assertNull(SuggestedName.pick(listOf("+91 84558 15499", "08455815499"), null))
    }

    @Test fun keepsNamesThatContainDigits() {
        assertEquals("Shop 24x7", SuggestedName.pick(listOf("Shop 24x7"), null))
    }

    @Test fun emptyWhenNothingKnown() {
        assertNull(SuggestedName.pick(emptyList(), null))
    }
}
