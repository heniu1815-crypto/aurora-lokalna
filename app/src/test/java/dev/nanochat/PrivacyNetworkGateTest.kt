package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class PrivacyNetworkGateTest {
    @Test fun startupFailsClosedAndNoNewContactCanBeginWhileBlocked() {
        val gate = PrivacyNetworkGate(initiallyRestricted = true)
        assertThrows(PrivacyNetworkBlocked::class.java) { gate.allowRequest() }
        gate.setRestricted(false)
        gate.allowRequest().check()
    }

    @Test fun enablingRevokesExistingPermitsAndInterruptsEachActiveContact() {
        val interrupts = mutableListOf<() -> Unit>()
        val gate = PrivacyNetworkGate(initiallyRestricted = false, interrupt = interrupts::add)
        val old = gate.allowRequest()
        var disconnects = 0
        val tracked = old.track { disconnects++ }
        old.track { disconnects++ }.close() // already closed, so no duplicate disconnect
        val other = gate.allowRequest()
        other.track { disconnects++ }
        gate.setRestricted(true)
        assertEquals(2, interrupts.size)
        assertEquals(0, disconnects)
        assertThrows(PrivacyNetworkBlocked::class.java) { old.check() }
        assertThrows(PrivacyNetworkBlocked::class.java) { other.track { fail("revoked contacts cannot register") } }
        assertThrows(PrivacyNetworkBlocked::class.java) { gate.allowRequest() }
        interrupts.forEach { it() }
        tracked.close()
        assertEquals(2, disconnects)
    }

    @Test fun reenablingDoesNotReviveLeasesFromThePreviousWindow() {
        val gate = PrivacyNetworkGate(initiallyRestricted = false)
        val abandoned = gate.allowRequest()
        gate.setRestricted(true)
        gate.setRestricted(false)
        assertThrows(PrivacyNetworkBlocked::class.java) { abandoned.check() }
        gate.allowRequest().check()
    }
}
