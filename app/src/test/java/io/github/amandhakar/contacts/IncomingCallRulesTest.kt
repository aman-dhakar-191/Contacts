package io.github.amandhakar.contacts

import io.github.amandhakar.contacts.util.IncomingCallRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingCallRulesTest {
    private val own = "io.github.amandhakar.contacts"
    private val home = setOf("com.miui.home")

    private fun open(locked: Boolean = false, screenOn: Boolean = true, fg: String?, enabled: Boolean = true) =
        IncomingCallRules.shouldOpenCallScreen(enabled, locked, screenOn, fg, own, home)

    @Test fun lockedOrScreenOffOpens() {
        assertTrue(open(locked = true, fg = "com.whatsapp"))
        assertTrue(open(screenOn = false, fg = "com.whatsapp"))
    }

    @Test fun homeScreenOpens() = assertTrue(open(fg = "com.miui.home"))

    @Test fun ownAppOpens() = assertTrue(open(fg = own))

    @Test fun otherAppKeepsHeadsUp() = assertFalse(open(fg = "com.whatsapp"))

    @Test fun unknownForegroundKeepsHeadsUp() = assertFalse(open(fg = null))

    @Test fun switchedOffNeverOpens() = assertFalse(open(locked = true, fg = null, enabled = false))

    @Test fun foregroundIsLastResumed() {
        val events = listOf("com.whatsapp" to 1, "com.whatsapp" to 2, "com.miui.home" to 1, "com.miui.home" to 23)
        assertEquals("com.miui.home", IncomingCallRules.foregroundPackage(events))
        assertNull(IncomingCallRules.foregroundPackage(listOf("x" to 2)))
    }

    @Test fun dndRules() {
        assertFalse(IncomingCallRules.shouldRingThroughDnd(false, 2, null))
        assertFalse(IncomingCallRules.shouldRingThroughDnd(true, IncomingCallRules.FILTER_ALL, null))
        assertFalse(IncomingCallRules.shouldRingThroughDnd(true, 2, true))
        assertTrue(IncomingCallRules.shouldRingThroughDnd(true, 2, false))
        assertTrue(IncomingCallRules.shouldRingThroughDnd(true, 3, null))
    }
}
