package dev.nanochat

internal class PrivacyNetworkBlocked : IllegalStateException(
    "Internet Aurory jest zablokowany. Zmień to w Ustawienia → Połączenia i modele."
)

/**
 * Process-local authorization of direct Aurora transports. Changing to offline
 * revokes every existing lease, even if the user later re-enables access.
 */
internal class PrivacyNetworkGate(
    initiallyRestricted: Boolean,
    private val interrupt: (() -> Unit) -> Unit = { it() },
) {
    private val lock = Any()
    private var restricted = initiallyRestricted
    private var epoch = 0L
    private val contacts = linkedMapOf<Any, () -> Unit>()

    fun allowRequest(): Lease = synchronized(lock) {
        if (restricted) throw PrivacyNetworkBlocked()
        Lease(epoch)
    }

    fun setRestricted(value: Boolean) {
        val disconnect = synchronized(lock) {
            if (value == restricted) return
            restricted = value
            if (value) {
                epoch++
                contacts.values.toList().also { contacts.clear() }
            } else emptyList()
        }
        // Real Android sockets are disconnected off the UI thread, not under our lock.
        disconnect.forEach { callback -> interrupt { runCatching(callback) } }
    }

    inner class Lease internal constructor(private val issuedAt: Long) {
        private fun validate() {
            if (restricted || issuedAt != epoch) throw PrivacyNetworkBlocked()
        }

        fun check() = synchronized(lock) { validate() }

        /** Register before calling a URLConnection method that could dial a socket. */
        fun track(disconnect: () -> Unit): AutoCloseable {
            val id = Any()
            synchronized(lock) {
                validate()
                contacts[id] = disconnect
            }
            return AutoCloseable { synchronized(lock) { contacts.remove(id) } }
        }
    }
}
