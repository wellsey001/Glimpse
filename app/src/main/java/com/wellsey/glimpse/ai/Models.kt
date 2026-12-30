package com.wellsey.glimpse.ai

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.wellsey.glimpse.data.immich.Immich
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File

/** A model file fetched once from Hugging Face and kept on the phone. */
data class ModelFile(val name: String, val url: String, val bytes: Long)

/** On-device smart features that need a one-time download. */
enum class AiFeature(val title: String, val files: List<ModelFile>) {
    /** MobileCLIP (Apple): smart categories and search by description. */
    Search(
        "Smart categories & search",
        listOf(
            ModelFile("tokenizer.json", "https://huggingface.co/Xenova/mobileclip_s0/resolve/main/tokenizer.json", 2_224_081),
            ModelFile("text.onnx", "https://huggingface.co/Xenova/mobileclip_s0/resolve/main/onnx/text_model_quantized.onnx", 42_799_238),
            ModelFile("vision.onnx", "https://huggingface.co/Xenova/mobileclip_s0/resolve/main/onnx/vision_model_quantized.onnx", 11_846_843),
        ),
    ),

    /** MobileSAM: tap a subject to cut it out. */
    Cutout(
        "Subject cutout",
        listOf(
            ModelFile("encoder.onnx", "https://huggingface.co/Acly/MobileSAM/resolve/main/mobile_sam_image_encoder.onnx", 28_157_093),
            ModelFile("decoder.onnx", "https://huggingface.co/Acly/MobileSAM/resolve/main/sam_mask_decoder_single.onnx", 16_501_323),
        ),
    ),

    /** InsightFace recognition (the small model Immich uses): groups faces into people. */
    People(
        "People grouping",
        listOf(
            ModelFile("face.onnx", "https://huggingface.co/immich-app/buffalo_s/resolve/main/recognition/model.onnx", 13_616_099),
        ),
    );

    val totalBytes: Long get() = files.sumOf { it.bytes }
}

sealed interface ModelState {
    data object Missing : ModelState
    data class Downloading(val done: Long, val total: Long) : ModelState
    data object Ready : ModelState
    data class Failed(val message: String) : ModelState
}

/** Downloads, keeps and loads the on-device models. */
object Models {
    private lateinit var dir: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<AiFeature, Job>()

    private val _state = MutableStateFlow<Map<AiFeature, ModelState>>(emptyMap())
    val state: StateFlow<Map<AiFeature, ModelState>> = _state.asStateFlow()

    val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    fun init(c: Context) {
        dir = File(c.filesDir, "models")
        _state.value = AiFeature.entries.associateWith { if (isReady(it)) ModelState.Ready else ModelState.Missing }
    }

    fun file(f: AiFeature, name: String) = File(File(dir, f.name), name)

    fun isReady(f: AiFeature) = f.files.all { file(f, it.name).let { x -> x.exists() && x.length() > 0 } }

    private fun set(f: AiFeature, s: ModelState) {
        _state.value = _state.value + (f to s)
    }

    /** Fetches a feature's files in the background. [onDone] runs once they're all in place. */
    fun download(f: AiFeature, onDone: () -> Unit = {}) {
        if (jobs[f]?.isActive == true) return
        jobs[f] = scope.launch {
            val folder = File(dir, f.name).apply { mkdirs() }
            var done = 0L
            set(f, ModelState.Downloading(0, f.totalBytes))
            try {
                for (m in f.files) {
                    val target = File(folder, m.name)
                    if (target.exists() && target.length() > 0) { done += m.bytes; continue }
                    val part = File(folder, m.name + ".part").apply { delete() }
                    Immich.http.newCall(Request.Builder().url(m.url).build()).execute().use { r ->
                        if (!r.isSuccessful) error("Download failed (error ${r.code})")
                        val body = r.body ?: error("Empty download")
                        body.byteStream().use { input ->
                            part.outputStream().use { out ->
                                val buf = ByteArray(256 * 1024)
                                var last = 0L
                                while (isActive) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    if (done - last > 512 * 1024) { last = done; set(f, ModelState.Downloading(done, f.totalBytes)) }
                                }
                            }
                        }
                    }
                    if (!isActive) { part.delete(); return@launch }
                    if (!part.renameTo(target)) error("Couldn't save ${m.name}")
                }
                set(f, ModelState.Ready)
                onDone()
            } catch (e: Exception) {
                set(f, ModelState.Failed(if (e is java.io.IOException) "No connection — try again on Wi-Fi" else e.message ?: "Download failed"))
            }
        }
    }

    fun cancel(f: AiFeature) {
        jobs[f]?.cancel()
        set(f, if (isReady(f)) ModelState.Ready else ModelState.Missing)
    }

    /** Deletes a feature's files to free up space. */
    fun remove(f: AiFeature) {
        jobs[f]?.cancel()
        File(dir, f.name).deleteRecursively()
        set(f, ModelState.Missing)
    }

    /** Opens a model for running. Uses a few CPU threads; close it when finished. */
    fun session(f: AiFeature, name: String): OrtSession {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        return env.createSession(file(f, name).absolutePath, opts)
    }
}
