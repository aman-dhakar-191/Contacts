package io.github.amandhakar.contacts

import io.github.amandhakar.contacts.agent.NameMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NameMatchTest {
    private fun hit(q: String, name: String, nick: List<String> = emptyList()) = NameMatch.score(q, name, nick).value > 0

    @Test fun exactAndPartial() {
        assertEquals(120, NameMatch.score("nandani", "Nandani").value)
        assertTrue(hit("nand", "Nandani Sharma"))
        assertTrue(hit("sharma", "Nandani Sharma"))
    }

    @Test fun misspelledNames() {
        assertTrue(hit("nandini", "Nandani"))
        assertTrue(hit("maasum", "Masum Ali"))
        assertTrue(hit("rahool", "Rahul"))
        assertTrue(hit("priyanka", "Priyanaka"))
        assertTrue(hit("jon", "John Smith"))
    }

    @Test fun nicknamesAndAccents() {
        assertTrue(hit("bunty", "Rakesh Kumar", listOf("Bunty")))
        assertEquals("nickname", NameMatch.score("bunty", "Rakesh Kumar", listOf("Bunty")).how)
        assertTrue(hit("jose", "José Álvarez"))
    }

    @Test fun everyWordMustMatch() {
        assertTrue(hit("nandini sharma", "Nandani Sharma"))
        assertTrue(!hit("nandini verma", "Nandani Sharma"))
    }

    @Test fun unrelatedNamesDoNotMatch() {
        assertTrue(!hit("ravi", "Rohan"))
        assertTrue(!hit("amit", "Sumit Jain") || NameMatch.score("amit", "Sumit Jain").value < 70)
        assertTrue(!hit("mom", "Tom"))
        assertTrue(!hit("nandini", "Vandana"))
    }

    @Test fun exactBeatsClose() {
        assertTrue(NameMatch.score("rahul", "Rahul").value > NameMatch.score("rahul", "Rahool").value)
    }
}
