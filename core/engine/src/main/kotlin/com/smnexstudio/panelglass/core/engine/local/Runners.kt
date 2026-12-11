package com.smnexstudio.panelglass.core.engine.local

import android.content.Context
import android.os.Build
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import com.smnexstudio.panelglass.core.model.QwenBackend
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "LocalLlmEngine"
/** After a cancel the native side still has to unwind before its conversation may be closed. */
private const val CANCEL_DRAIN_MS = 5_000L

/** Which of his two manual choices a load could not honour, so the app can say where the model really ran. */
enum class BackendFallback { FROM_CPU, FROM_GPU }

/**
 * The backends a model is loaded on, in order, for one choice. Automatic is what this app has always done: the CPU alone
 * on a phone the model belongs on the CPU, the GPU with the CPU after it everywhere else. A manual choice is tried first
 * and the automatic order after it, so a choice that cannot load costs a notice rather than the run.
 */
internal object BackendPlans {
    const val GPU = "gpu"
    const val CPU = "cpu"

    /** The automatic order on this phone. */
    fun auto(autoOnCpu: Boolean): List<String> = if (autoOnCpu) listOf(CPU) else listOf(GPU, CPU)

    /** Every order to try for [choice], the one he asked for first; a repeat of the same order is tried once. */
    fun attempts(choice: QwenBackend, autoOnCpu: Boolean): List<List<String>> {
        val first = when (choice) {
            QwenBackend.CPU -> listOf(CPU)
            QwenBackend.GPU -> listOf(GPU, CPU)
            QwenBackend.AUTO -> return listOf(auto(autoOnCpu))
        }
        val second = auto(autoOnCpu)
        return if (second == first) listOf(first) else listOf(first, second)
    }

    /** Which choice had to be given up for [used], or null when it was honoured, or when there was no choice to keep. */
    fun fallback(choice: QwenBackend, used: String): BackendFallback? = when {
        choice == QwenBackend.AUTO -> null
        choice == QwenBackend.CPU && used != CPU -> BackendFallback.FROM_CPU
        choice == QwenBackend.GPU && used != GPU -> BackendFallback.FROM_GPU
        else -> null
    }
}

/**
 * A `.litertlm` model through LiteRT-LM, the runtime of Google's AI Edge Gallery. The file carries its own chat
 * template, so the prompt goes in as a system instruction plus one user turn of a fresh [com.google.ai.edge.litertlm.Conversation]
 * per completion (no history between calls). [choice] decides which backends are tried and in what order (Settings ›
 * Models › On-device models run on); emulators go straight to the CPU. LiteRT-LM exposes no tokenizer, so [tokens] is
 * null and the engine budgets by characters.
 *
 * [cpuThreads] is the one knob the runtime offers over the CPU backend's own threads (`Backend.CPU(numOfThreads)`, which
 * `Engine.initialize` hands to the native engine). The GPU backend has no such setting, so a count only applies where the
 * CPU is the backend in use; null leaves the runtime's default, which is what every build before the setting used.
 */
class LiteRtLmRunner(
    context: Context, modelPath: String, maxTokens: Int,
    /** Where the settings ask the model to run; [QwenBackend.AUTO] is the order this app has always used. */
    choice: QwenBackend = QwenBackend.AUTO,
    /** What Automatic lands on for this model on this phone, which is also the order a failed choice falls back to. */
    autoOnCpu: Boolean = false,
    cpuThreads: Int? = null,
) : LlmRunner {
    private val engine: Engine
    val backend: String
    /** The choice that could not load, when the automatic order was used instead; null when it was honoured. */
    override val fallback: BackendFallback?

    init {
        val cache = File(context.cacheDir, "litertlm").apply { mkdirs() }.absolutePath
        val emulator = isEmulator()
        val attempts = if (emulator) listOf(listOf(BackendPlans.CPU)) else BackendPlans.attempts(choice, autoOnCpu)
        var loaded: Engine? = null
        var used = ""
        for (order in attempts) {
            for (name in order) {
                val started = System.currentTimeMillis()
                val where = if (name == BackendPlans.GPU) Backend.GPU() else Backend.CPU(cpuThreads)
                // The constructor fails as readily as initialize does (a file the runtime cannot map, a phone without
                // the room for it), and it used to sit outside the try: that failure ended the whole attempt list
                // instead of moving on to the next backend.
                var created: Engine? = null
                try {
                    created = Engine(EngineConfig(modelPath = modelPath, backend = where, maxNumTokens = maxTokens, cacheDir = cache))
                    created.initialize()
                    loaded = created; used = name
                    android.util.Log.i(TAG, "LiteRT-LM loaded on $name in ${System.currentTimeMillis() - started} ms")
                    break
                } catch (t: Exception) {
                    android.util.Log.w(TAG, "LiteRT-LM $name backend failed: ${t::class.simpleName}")
                    runCatching { created?.close() }
                }
            }
            if (loaded != null) break
        }
        engine = loaded ?: throw IllegalStateException("LiteRT-LM could not load the model")
        backend = used
        // An emulator has no GPU to have been denied, so a CPU there is not a fallback from anything.
        fallback = if (emulator) null else BackendPlans.fallback(choice, used)
    }

    override suspend fun complete(prompt: ChatPrompt): String = complete(prompt) { false }

    override suspend fun complete(prompt: ChatPrompt, done: (String) -> Boolean): String {
        val conversation = engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(prompt.system),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.2),
            ),
        )
        val acc = StringBuilder()
        val stopped = AtomicBoolean(false)
        val ended = CountDownLatch(1)
        val started = System.currentTimeMillis()
        var chunks = 0
        try {
            val out = suspendCancellableCoroutine<String> { cont ->
                conversation.sendMessageAsync(prompt.user, object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val piece = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                        val soFar = synchronized(acc) {
                            chunks++
                            // Streamed pieces are deltas; a runtime that resent the whole text so far is handled too.
                            if (acc.isNotEmpty() && piece.length >= acc.length && piece.startsWith(acc)) acc.setLength(0)
                            acc.append(piece); acc.toString()
                        }
                        if (!stopped.get() && done(soFar) && stopped.compareAndSet(false, true)) {
                            ForkJoinPool.commonPool().execute { runCatching { conversation.cancelProcess() } }
                        }
                    }

                    override fun onDone() {
                        ended.countDown()
                        if (cont.isActive) cont.resume(synchronized(acc) { acc.toString() })
                    }

                    override fun onError(throwable: Throwable) {
                        ended.countDown()
                        if (!cont.isActive) return
                        // A generation we stopped ourselves may end as an error: the streamed text is the reply.
                        if (stopped.get()) cont.resume(synchronized(acc) { acc.toString() }) else cont.resumeWithException(throwable)
                    }
                })
                cont.invokeOnCancellation { runCatching { conversation.cancelProcess() } }
            }
            android.util.Log.i(
                TAG,
                "generate ($backend): reply ${out.length} chars / $chunks chunks in ${System.currentTimeMillis() - started} ms" +
                    if (stopped.get()) " (stopped early)" else "",
            )
            return out
        } finally {
            runCatching { ended.await(CANCEL_DRAIN_MS, TimeUnit.MILLISECONDS) }
            runCatching { conversation.close() }
        }
    }

    override fun close() { engine.close() }

    private fun isEmulator(): Boolean =
        Build.FINGERPRINT.contains("generic") || Build.HARDWARE.contains("ranchu") || Build.PRODUCT.contains("sdk_gphone")
}
