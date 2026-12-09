package dev.nanochat

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.*

private const val PROBE = 1
private const val COMPLETE = 2
private const val TIMEOUT_MS = 90_000L

/** Separate process for parsing and first inference of a user-provided native model. */
class TpuProbeService : Service() {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var probeRunning = false // accessed only on main looper
    private val endpoint = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.what != PROBE) return@Handler false
        val reply = message.replyTo ?: return@Handler true
        val basename = message.data.getString("basename")
        val cap = message.data.getInt("cap")
        if (probeRunning || basename == null || cap !in 512..8192) {
            respond(reply, 0, "Test TPU jest zajęty lub otrzymał nieprawidłowy plik.")
            return@Handler true
        }
        probeRunning = true
        worker.launch {
            val result = try {
                TensorTpuRuntime(applicationContext, probeOnly = true).inspectAndProbe(basename, cap) to null
            } catch (e: CancellationException) {
                throw e
            } catch (e: LinkageError) {
                0 to "Brak wymaganej biblioteki TPU lub niezgodna wersja LiteRT."
            } catch (e: Exception) {
                val detail = generateSequence<Throwable>(e) { it.cause }.take(4)
                    .mapNotNull { it.message?.lineSequence()?.firstOrNull()?.take(160) }
                    .distinct().joinToString(" ")
                0 to detail.take(300).ifBlank { "Pakiet nie rozpoczął generacji na Tensor G6." }
            }
            withContext(Dispatchers.Main.immediate) {
                probeRunning = false
                respond(reply, result.first, result.second)
            }
        }
        true
    })

    private fun respond(to: Messenger, tokens: Int, error: String?) {
        val message = Message.obtain(null, COMPLETE).apply {
            data = Bundle().apply {
                putInt("tokens", tokens)
                putString("error", error)
            }
        }
        runCatching { to.send(message) }
    }

    override fun onBind(intent: Intent?): IBinder = endpoint.binder

    override fun onDestroy() {
        worker.cancel()
        super.onDestroy()
        // This manifest component owns its process. On an abandoned probe a JNI call
        // may ignore coroutine cancellation; do not keep that call using the TPU.
        if (probeRunning) android.os.Process.killProcess(android.os.Process.myPid())
    }
}

internal object TpuProbeClient {
    suspend fun run(context: Context, basename: String, cap: Int): Int = withContext(Dispatchers.Main.immediate) {
        val result = CompletableDeferred<Int>()
        val inbox = Messenger(Handler(Looper.getMainLooper()) { response ->
            if (response.what != COMPLETE) return@Handler false
            val tokens = response.data.getInt("tokens")
            if (tokens in 512..cap) result.complete(tokens)
            else result.completeExceptionally(IllegalStateException(
                response.data.getString("error") ?: "Pakiet nie przeszedł próbnej generacji na Tensor G6.",
            ))
            true
        })
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (result.isCompleted) return
                val request = Message.obtain(null, PROBE).apply {
                    replyTo = inbox
                    data = Bundle().apply { putString("basename", basename); putInt("cap", cap) }
                }
                try { Messenger(binder).send(request) }
                catch (_: android.os.RemoteException) { disconnected() }
            }
            override fun onServiceDisconnected(name: ComponentName) { disconnected() }
            override fun onBindingDied(name: ComponentName) { disconnected() }
            override fun onNullBinding(name: ComponentName) { disconnected() }
            private fun disconnected() {
                result.completeExceptionally(IllegalStateException(
                    "Proces testowy TPU się zatrzymał. Sprawdź zgodność pakietu z Tensor G6 i wersją LiteRT.",
                ))
            }
        }

        val intent = Intent(context, TpuProbeService::class.java)
        val bound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        try {
            check(bound) { "Nie udało się uruchomić procesu testowego TPU." }
            withTimeoutOrNull(TIMEOUT_MS) { result.await() }
                ?: error("Test TPU przekroczył 90 sekund. Model nie został włączony.")
        } finally {
            result.cancel()
            // Android tracks the binding even when bindService returns false.
            runCatching { context.unbindService(connection) }
        }
    }
}
