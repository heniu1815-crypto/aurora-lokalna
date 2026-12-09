package dev.nanochat

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/** Global app setting for Aurora-owned networking, not a system firewall. */
internal object PrivacyMode {
    private const val PREFS = "aurora-network-privacy-v1"
    private const val BLOCK = "restrict-direct-internet"
    private val disconnects = Executors.newCachedThreadPool { task ->
        Thread(task, "aurora-network-disconnect").apply { isDaemon = true }
    }
    private val gate = PrivacyNetworkGate(initiallyRestricted = true) { abort -> disconnects.execute { abort() } }
    private val _blocked = MutableStateFlow(true)
    val blocked = _blocked.asStateFlow()
    private var prefs: SharedPreferences? = null

    @Synchronized
    fun initialize(context: Context) {
        if (prefs != null) return
        val storage = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val restricted = runCatching { storage.getBoolean(BLOCK, false) }.getOrDefault(true)
        prefs = storage
        gate.setRestricted(restricted)
        _blocked.value = restricted
    }

    fun begin(): PrivacyNetworkGate.Lease = gate.allowRequest()

    /** Called on a worker thread. A failed write never enables networking. */
    @Synchronized
    fun change(restricted: Boolean): Boolean {
        val storage = prefs ?: return false
        if (restricted) {
            gate.setRestricted(true)
            _blocked.value = true
        }
        val persisted = runCatching { storage.edit().putBoolean(BLOCK, restricted).commit() }.getOrDefault(false)
        if (!restricted && persisted) {
            gate.setRestricted(false)
            _blocked.value = false
        }
        return persisted
    }
}
