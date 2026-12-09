package dev.nanochat

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.javascriptengine.EvaluationResultSizeLimitExceededException
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptSandbox
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Experimental fixed-fixture trial. Not a tool action: only a manual, per-run UI
 * gesture may opt in. Never send project, conversation or user files to this runner.
 * Do not enable before testing the provider on the physical Android target.
 */
internal object IntervalSandboxTrial {
    internal const val HEAP_BYTES = 16L * 1024 * 1024
    internal const val OUTPUT_BYTES = 8 * 1024
    private const val INPUT_CHARS = 4096
    private const val START_MS = 4000L
    private const val RUN_MS = 1500L
    private val direct = Executor { it.run() }
    private val busy = AtomicBoolean()

    enum class State { DISABLED, UNSUPPORTED, BUSY, BAD_INPUT, DEADLINE, OUTPUT_LIMIT, ERROR, COMPLETED }
    data class Result(val state: State, val matched: Int = 0, val total: Int = 0)
    private data class Case(val input: String, val expected: String)
    private val cases = listOf(
        Case("[]", "[]"),
        Case("[[5,7],[1,3],[2,4]]", "[[1,4],[5,7]]"),
        Case("[[0,2],[2,5],[9,9]]", "[[0,5],[9,9]]"),
        Case("[[-8,-5],[-7,-6],[5,5],[5,5]]", "[[-8,-5],[5,5]]"),
        Case("[[2,5],[3,4],[1,9]]", "[[1,9]]"),
    )

    suspend fun run(context: Context, manualOptIn: Boolean, functionDefinition: String): Result {
        if (!manualOptIn) return Result(State.DISABLED)
        if (functionDefinition.isBlank() || functionDefinition.length > INPUT_CHARS) return Result(State.BAD_INPUT)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return Result(State.UNSUPPORTED)
        if (!busy.compareAndSet(false, true)) return Result(State.BUSY)
        return try {
            runInterruptible(Dispatchers.IO) { runAndroid(context.applicationContext, functionDefinition) }
        } finally {
            busy.set(false)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun runAndroid(context: Context, definition: String): Result {
        return try {
            if (!JavaScriptSandbox.isSupported()) return Result(State.UNSUPPORTED)
            open(context).use { sandbox ->
                if (!sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE) ||
                    !sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) {
                    return Result(State.UNSUPPORTED)
                }
                val isolate = sandbox.createIsolate(IsolateStartupParameters().apply {
                    setMaxHeapSizeBytes(HEAP_BYTES)
                    setMaxEvaluationReturnSizeBytes(OUTPUT_BYTES)
                })
                val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RUN_MS)
                fun awaitJs(src: String): String {
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0) throw TimeoutException()
                    val value = isolate.evaluateJavaScriptAsync(src).get(remaining, TimeUnit.NANOSECONDS)
                    if (value.toByteArray(Charsets.UTF_8).size > OUTPUT_BYTES) throw LocalOutputLimit()
                    return value
                }
                // Synthetic literals only. Never provide named data, file descriptors, ports,
                // console callbacks, or an Android/app bridge to this standalone JS engine.
                val inputs = cases.joinToString(",", "[", "]") { it.input }
                val quoted = StrictJson.printed(JsonValue.Str("\"use strict\";\n" + definition + "\n;return mergeIntervals;"))
                val wrapper = """
                    (() => {
                      "use strict";
                      const stringify = JSON.stringify;
                      const cases = $inputs;
                      const results = [];
                      Object.setPrototypeOf(results, null);
                      const fn = Function($quoted)();
                      for (let i = 0; i < cases.length; i++) results[i] = fn(cases[i]);
                      return stringify(results);
                    })()
                """.trimIndent()
                val observed = (StrictJson.parse(awaitJs(wrapper)) as? JsonValue.Arr)?.items
                if (observed == null || observed.size != cases.size) return Result(State.ERROR)
                val matched = cases.indices.count { StrictJson.parse(cases[it].expected) == observed[it] }
                Result(State.COMPLETED, matched, cases.size)
            }
        } catch (_: TimeoutException) {
            Result(State.DEADLINE)
        } catch (e: ExecutionException) {
            // Do not surface arbitrary script exceptions or log model code.
            Result(if (e.cause is EvaluationResultSizeLimitExceededException) State.OUTPUT_LIMIT else State.ERROR)
        } catch (_: LocalOutputLimit) {
            Result(State.OUTPUT_LIMIT)
        } catch (_: RuntimeException) {
            Result(State.ERROR)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun open(context: Context): JavaScriptSandbox {
        val pending: ListenableFuture<JavaScriptSandbox> = JavaScriptSandbox.createDedicatedSandboxAsync(context)
        return try {
            pending.get(START_MS, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            closeLateConnection(pending)
            throw e
        } catch (e: InterruptedException) {
            closeLateConnection(pending)
            throw e
        }
    }

    private fun closeLateConnection(pending: ListenableFuture<JavaScriptSandbox>) {
        // Do not merely cancel the future: if the service binds later, close its sandbox.
        pending.addListener({ runCatching { pending.get().close() } }, direct)
    }

    private class LocalOutputLimit : RuntimeException()
}
