package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class RevisionProposalTest {
    @Test fun appendPreservesOriginalBytesAndLineEndings() {
        val source = "﻿Zażółć\r\ngęślą".encodeToByteArray()
        val before = source.copyOf()
        val p = RevisionProposal.append(source, "\r\njaźń", 128)
        assertArrayEquals(before, source)
        assertEquals("﻿Zażółć\r\ngęślą\r\njaźń", p.content)
        assertEquals(RevisionKind.APPEND, p.kind)
        assertTrue(p.sourceMatches(before))
        assertTrue(p.proposalMatches(p.content.encodeToByteArray()))
        assertFalse(p.sourceMatches("﻿Zażółć\ngęślą".encodeToByteArray()))
        assertFalse(p.proposalMatches(p.content.trimEnd('ń').encodeToByteArray()))
    }

    @Test fun replaceRequiresAnExactUniqueMatch() {
        assertEquals("Dane: Łódź • 42", RevisionProposal.replace(
            "Dane: Łódź • 24".encodeToByteArray(), "24", "42", 128
        ).content)
        assertThrows(IllegalArgumentException::class.java) {
            RevisionProposal.replace("ababa".encodeToByteArray(), "aba", "x", 128)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RevisionProposal.replace("zażółć".encodeToByteArray(), "zazolc", "x", 128)
        }
    }

    @Test fun receiptHasKnownExactByteDigests() {
        val p = RevisionProposal.replace("abc".encodeToByteArray(), "abc", "", 4)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", p.sourceSha256)
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", p.proposalSha256)
        val receipt = p.receipt("oryginał.md", "oryginał-propozycja-b222acdf.md")
        assertTrue(receipt.contains("Nie zmieniono oryginału oryginał.md"))
        assertTrue(receipt.contains("SHA-256 źródła: ${p.sourceSha256}"))
        assertTrue(receipt.contains("SHA-256 propozycji: ${p.proposalSha256}"))
    }

    @Test fun byteBudgetAndUnsafeOrNoopInputsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { RevisionProposal.append("ą".encodeToByteArray(), "ź", 3) }
        assertThrows(IllegalArgumentException::class.java) { RevisionProposal.append("too long".encodeToByteArray(), "a", 3) }
        assertThrows(IllegalArgumentException::class.java) { RevisionProposal.append(byteArrayOf(0xc3.toByte(), 0x28), "a", 128) }
        assertThrows(IllegalArgumentException::class.java) { RevisionProposal.append("a".encodeToByteArray(), "", 128) }
        assertThrows(IllegalArgumentException::class.java) { RevisionProposal.replace("abc".encodeToByteArray(), "ab", "ab", 128) }
    }
}
