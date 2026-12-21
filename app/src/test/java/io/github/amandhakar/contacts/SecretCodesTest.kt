package io.github.amandhakar.contacts

import io.github.amandhakar.contacts.util.SecretCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SecretCodesTest {
    @Test fun findsTheCode() {
        assertEquals("284", SecretCodes.parse("*#*#284#*#*"))
        assertEquals("4636", SecretCodes.parse("*#*#4636#*#*"))
        assertEquals("6484", SecretCodes.parse(" *#*#6484#*#* "))
    }

    @Test fun ignoresEverythingElse() {
        assertNull(SecretCodes.parse("*#*#284#*#")) // not finished yet
        assertNull(SecretCodes.parse("*#*##*#*")) // no code
        assertNull(SecretCodes.parse("*#06#"))
        assertNull(SecretCodes.parse("*123#"))
        assertNull(SecretCodes.parse("9876543210"))
        assertNull(SecretCodes.parse("*#*#28 4#*#*"))
    }
}
