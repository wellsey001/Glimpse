package com.wellsey.glimpse.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.sqrt

/** MobileCLIP: turns pictures and descriptions into comparable vectors. */
object Clip {
    const val SIZE = 256

    private var text: OrtSession? = null
    private var tokenizer: ClipTokenizer? = null

    @Synchronized
    fun embedText(query: String): FloatArray {
        val tok = tokenizer ?: ClipTokenizer(Models.file(AiFeature.Search, "tokenizer.json")).also { tokenizer = it }
        val s = text ?: Models.session(AiFeature.Search, "text.onnx").also { text = it }
        val ids = tok.encode(query)
        val inputs = HashMap<String, OnnxTensor>()
        val env = Models.env
        for (name in s.inputNames) {
            inputs[name] = if (name.contains("mask")) {
                val mask = LongArray(ids.size) { if (it == 0 || ids[it] != 0L) 1 else 0 }
                OnnxTensor.createTensor(env, LongBuffer.wrap(mask), longArrayOf(1, ids.size.toLong()))
            } else {
                OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong()))
            }
        }
        try {
            s.run(inputs).use { r ->
                val name = s.outputNames.firstOrNull { it.contains("embed") } ?: s.outputNames.first()
                return normalise(first(r.get(name).get().value))
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    /** Opens the picture model; the caller closes it when done (it's only needed while indexing). */
    fun openVision(): OrtSession = Models.session(AiFeature.Search, "vision.onnx")

    fun embedImage(s: OrtSession, bmp: Bitmap): FloatArray {
        val px = prepare(bmp)
        val t = OnnxTensor.createTensor(Models.env, FloatBuffer.wrap(px), longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong()))
        try {
            s.run(mapOf(s.inputNames.first() to t)).use { r ->
                val name = s.outputNames.firstOrNull { it.contains("embed") } ?: s.outputNames.first()
                return normalise(first(r.get(name).get().value))
            }
        } finally {
            t.close()
        }
    }

    /** Releases the text model (e.g. when memory is low). */
    @Synchronized
    fun release() {
        text?.close(); text = null
    }

    @Suppress("UNCHECKED_CAST")
    private fun first(v: Any): FloatArray = when (v) {
        is Array<*> -> v[0] as FloatArray
        is FloatArray -> v
        else -> error("Unexpected model output")
    }

    /** Shortest side to 256, centre crop, RGB 0..1, channels first. */
    private fun prepare(src: Bitmap): FloatArray {
        val scale = SIZE.toFloat() / minOf(src.width, src.height)
        val w = maxOf(SIZE, (src.width * scale).toInt())
        val h = maxOf(SIZE, (src.height * scale).toInt())
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        val x0 = (w - SIZE) / 2
        val y0 = (h - SIZE) / 2
        val pixels = IntArray(SIZE * SIZE)
        scaled.getPixels(pixels, 0, SIZE, x0, y0, SIZE, SIZE)
        if (scaled !== src) scaled.recycle()
        val out = FloatArray(3 * SIZE * SIZE)
        val plane = SIZE * SIZE
        for (i in 0 until plane) {
            val p = pixels[i]
            out[i] = ((p shr 16) and 0xff) / 255f
            out[plane + i] = ((p shr 8) and 0xff) / 255f
            out[2 * plane + i] = (p and 0xff) / 255f
        }
        return out
    }

    fun normalise(v: FloatArray): FloatArray {
        var sum = 0.0
        for (x in v) sum += x * x
        val n = sqrt(sum).toFloat().takeIf { it > 0f } ?: 1f
        return FloatArray(v.size) { v[it] / n }
    }
}
