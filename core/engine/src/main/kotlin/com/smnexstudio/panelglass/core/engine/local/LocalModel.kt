package com.smnexstudio.panelglass.core.engine.local

import android.app.ActivityManager
import android.content.Context
import com.smnexstudio.panelglass.core.model.EngineId
import com.smnexstudio.panelglass.core.model.QwenBackend

/**
 * The on-device translation models: LiteRT-LM `.litertlm` files, the format Google's AI Edge Gallery uses, downloaded
 * from Hugging Face on first use.
 */
enum class LocalModel(
    val engineId: EngineId,
    val label: String,
    val fileName: String,
    val url: String,
    val bytes: Long,
    /**
     * SHA-256 of the file at the commit pinned in [url] (Hugging Face's `X-Linked-ETag`). A download or a file on
     * disk that does not match is deleted, never loaded. Changing [url] means changing this too.
     */
    val sha256: String,
    /** Token budget shared by prompt and reply; never above the KV cache the file was converted with (`ekv…`). */
    val maxTokens: Int,
    /** Below this much RAM the model is not offered (Gallery's own minimum for the 2.6 GB Gemma 4 file). */
    val minRamGb: Int = 0,
) {
    QWEN15(
        EngineId.QWEN15_LOCAL, "Qwen 2.5 1.5B", "qwen2.5-1.5b-instruct-q8.litertlm",
        "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/19edb84c69a0212f29a6ef17ba0d6f278b6a1614/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        1_597_931_520L, "faa60663b333290c1496c499828b21d3e3254a788cacd8cce917ce0f761a2dc9", maxTokens = 4096,
    ),
    GEMMA4(
        EngineId.GEMMA4_LOCAL, "Gemma 4 E2B", "gemma-4-e2b-it.litertlm",
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1/gemma-4-E2B-it.litertlm",
        2_588_147_712L, "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c", maxTokens = 4096, minRamGb = 8,
    ),
    ;

    /** A partial or truncated file is refused: well over half the published size. */
    val minValidBytes: Long get() = bytes * 7 / 10

    companion object {
        fun of(id: EngineId): LocalModel? = entries.firstOrNull { it.engineId == id }

        /** A model file's name, or the `.part` a download writes beside it before renaming it. */
        private val MODEL_FILE = Regex(""".+\.(litertlm|task)(\.part)?$""")

        /**
         * Whether [name] in a models directory belongs to a model this release no longer offers, and is deleted on
         * start to give the space back.
         *
         * Every `.litertlm` and `.task` file is a model (the OCR detector is `.onnx`, manga-ocr and LaMa live in
         * subdirectories), so anything of those two extensions that is not an [entries] file is dead weight: a model
         * dropped from the app, or one renamed by a later release. A hand-maintained list of retired names missed
         * every renamed file, and left up to 2.6 GB on the phone that no screen could reach.
         */
        fun isStaleFile(name: String): Boolean =
            MODEL_FILE.matches(name) && name.removeSuffix(".part") !in entries.map { it.fileName }
    }
}

/** Physical RAM, for hiding models this device cannot hold. */
object DeviceMemory {
    /**
     * `totalMem` is what the kernel manages, not the marketed size: a phone sold as 8 GB reports about 7.2–7.6 GiB
     * (firmware and carve-outs take the rest). So "8 GB" is tested as ≥ 7 GiB, "6 GB" as ≥ 5 GiB, and so on.
     */
    fun meets(context: Context, marketedGb: Int): Boolean {
        if (marketedGb <= 0) return true
        val total = totalBytes(context)
        // A phone that will not say how much memory it has is not refused: the reading is the only reason to stop a
        // model the user picked. This is the one rule every caller asks, so the picker and the engine agree.
        return total <= 0 || total >= (marketedGb - 1).toLong() * GIB
    }

    @Volatile
    private var overrideBytes: Long? = null

    /**
     * RAM this process is told the device has, for a test.
     *
     * A Robolectric device answers with a few hundred megabytes, which hides every on-device model behind [meets] and
     * leaves a test unable to run one at all. Nothing in the app calls this: it is visible for testing and nothing else,
     * and the rig that sets it puts the real reading back when it closes.
     */
    @androidx.annotation.VisibleForTesting(otherwise = androidx.annotation.VisibleForTesting.PRIVATE)
    fun setTotalBytesForTest(bytes: Long?) {
        overrideBytes = bytes
    }

    fun totalBytes(context: Context): Long {
        overrideBytes?.let { return it }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }

    /**
     * Whether [model] belongs on the CPU with [choice] on this phone. [QwenBackend.AUTO] takes Qwen to the CPU below
     * [AUTO_GPU_MIN_GB]: on the GPU Qwen locks ~2.8 GB, which left an 8 GB phone 0.7 GB free while translating; on the
     * CPU it pins ~0.6 GB (docs/MEMORY_USAGE.md). Gemma keeps the GPU under Automatic, which is what it always did.
     */
    fun onCpu(context: Context, model: LocalModel, choice: QwenBackend): Boolean = when (choice) {
        QwenBackend.CPU -> true
        QwenBackend.GPU -> false
        QwenBackend.AUTO -> model == LocalModel.QWEN15 && !meets(context, AUTO_GPU_MIN_GB)
    }

    /** Marketed RAM from which [QwenBackend.AUTO] uses the GPU. */
    const val AUTO_GPU_MIN_GB = 6

    private const val GIB = 1024L * 1024 * 1024
}
