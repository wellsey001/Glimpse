package com.wellsey.glimpse.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/**
 * MobileSAM: look at a picture once ([prepare]), then pick out whatever is under the
 * points the user taps ([mask]).
 */
class SubjectCutter : Closeable {
    private val encoder: OrtSession = Models.session(AiFeature.Cutout, "encoder.onnx")
    private val decoder: OrtSession = Models.session(AiFeature.Cutout, "decoder.onnx")
    private var embedding: OnnxTensor? = null
    private var scale = 1f
    private var width = 0
    private var height = 0

    /** Runs the image encoder on [bmp] (the slow part, a second or two). */
    fun prepare(bmp: Bitmap) {
        embedding?.close()
        width = bmp.width; height = bmp.height
        scale = SIDE.toFloat() / maxOf(width, height)
        val rw = (width * scale).roundToInt().coerceAtLeast(1)
        val rh = (height * scale).roundToInt().coerceAtLeast(1)
        val resized = Bitmap.createScaledBitmap(bmp, rw, rh, true)
        val px = IntArray(rw * rh)
        resized.getPixels(px, 0, rw, 0, 0, rw, rh)

        val name = encoder.inputNames.first()
        val shape = (encoder.inputInfo[name]!!.info as TensorInfo).shape
        val env = Models.env
        val input = if (shape.size == 3) {
            // Model does its own normalising and padding: give it plain RGB, height × width × 3.
            val data = FloatArray(rw * rh * 3)
            for (i in px.indices) {
                val p = px[i]
                data[i * 3] = ((p shr 16) and 0xff).toFloat()
                data[i * 3 + 1] = ((p shr 8) and 0xff).toFloat()
                data[i * 3 + 2] = (p and 0xff).toFloat()
            }
            OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(rh.toLong(), rw.toLong(), 3))
        } else {
            // Normalise, channels first, padded to 1024 × 1024.
            val plane = SIDE * SIDE
            val data = FloatArray(3 * plane)
            for (y in 0 until rh) for (x in 0 until rw) {
                val p = px[y * rw + x]
                val o = y * SIDE + x
                data[o] = (((p shr 16) and 0xff) - 123.675f) / 58.395f
                data[plane + o] = (((p shr 8) and 0xff) - 116.28f) / 57.12f
                data[2 * plane + o] = ((p and 0xff) - 103.53f) / 57.375f
            }
            OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong()))
        }
        try {
            encoder.run(mapOf(name to input)).use { r ->
                val out = r.get(0) as OnnxTensor
                // Copy it out so it outlives the result.
                val fb = out.floatBuffer
                val copy = FloatArray(fb.remaining()).also { fb.get(it) }
                embedding = OnnxTensor.createTensor(env, FloatBuffer.wrap(copy), out.info.shape)
            }
        } finally {
            input.close()
            if (resized !== bmp) resized.recycle()
        }
    }

    /**
     * Which pixels belong to the object under the [points] (in pixels of the prepared picture).
     * [keep] says for each point whether it marks the object (true) or something to leave out.
     */
    fun mask(points: List<Pair<Float, Float>>, keep: List<Boolean>): BooleanArray {
        val emb = embedding ?: error("Not prepared")
        val env = Models.env
        val n = points.size + 1
        val coords = FloatArray(n * 2)
        val labels = FloatArray(n)
        points.forEachIndexed { i, (x, y) ->
            coords[i * 2] = x * scale; coords[i * 2 + 1] = y * scale
            labels[i] = if (keep.getOrElse(i) { true }) 1f else 0f
        }
        labels[n - 1] = -1f // padding point, as SAM expects without a box
        val tensors = HashMap<String, OnnxTensor>()
        for (name in decoder.inputNames) {
            tensors[name] = when (name) {
                "image_embeddings" -> emb
                "point_coords" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(coords), longArrayOf(1, n.toLong(), 2))
                "point_labels" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(labels), longArrayOf(1, n.toLong()))
                "mask_input" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(256 * 256)), longArrayOf(1, 1, 256, 256))
                "has_mask_input" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(0f)), longArrayOf(1))
                "orig_im_size" -> OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(height.toFloat(), width.toFloat())), longArrayOf(2))
                else -> error("Unexpected model input $name")
            }
        }
        try {
            decoder.run(tensors).use { r ->
                val name = decoder.outputNames.firstOrNull { it == "masks" } ?: decoder.outputNames.first()
                val t = r.get(name).get() as OnnxTensor
                val shape = t.info.shape
                val mh = shape[shape.size - 2].toInt()
                val mw = shape[shape.size - 1].toInt()
                val fb = t.floatBuffer
                val out = BooleanArray(width * height)
                if (mw == width && mh == height) {
                    for (i in out.indices) out[i] = fb.get(i) > 0f
                } else {
                    for (y in 0 until height) for (x in 0 until width) {
                        val sx = x * mw / width; val sy = y * mh / height
                        out[y * width + x] = fb.get(sy * mw + sx) > 0f
                    }
                }
                return out
            }
        } finally {
            tensors.forEach { (k, v) -> if (k != "image_embeddings") v.close() }
        }
    }

    override fun close() {
        embedding?.close()
        encoder.close()
        decoder.close()
    }

    companion object {
        const val SIDE = 1024

        /** The picture with everything outside [mask] made transparent, trimmed to the object. */
        fun cutout(src: Bitmap, mask: BooleanArray): Bitmap? {
            val w = src.width; val h = src.height
            var minX = w; var minY = h; var maxX = -1; var maxY = -1
            for (y in 0 until h) for (x in 0 until w) if (mask[y * w + x]) {
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
            }
            if (maxX < 0) return null
            val pad = 8
            minX = (minX - pad).coerceAtLeast(0); minY = (minY - pad).coerceAtLeast(0)
            maxX = (maxX + pad).coerceAtMost(w - 1); maxY = (maxY + pad).coerceAtMost(h - 1)
            val cw = maxX - minX + 1; val ch = maxY - minY + 1
            val px = IntArray(cw * ch)
            src.getPixels(px, 0, cw, minX, minY, cw, ch)
            for (y in 0 until ch) for (x in 0 until cw) {
                if (!mask[(y + minY) * w + (x + minX)]) px[y * cw + x] = 0
            }
            return Bitmap.createBitmap(px, cw, ch, Bitmap.Config.ARGB_8888)
        }
    }
}
