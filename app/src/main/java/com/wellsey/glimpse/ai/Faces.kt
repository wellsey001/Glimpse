package com.wellsey.glimpse.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A face found in a picture. [box] is 0..1 of the picture's width and height. */
data class FoundFace(val box: RectF, val landmarks: List<PointF> = emptyList())

/** Face detection with Google's on-device ML Kit (built into the app). */
object Faces {
    private val fast by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setMinFaceSize(0.04f)
                .build()
        )
    }
    private val withLandmarks by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setMinFaceSize(0.06f)
                .build()
        )
    }

    /**
     * Finds faces. With [landmarks] each face also gets five points in pixels
     * (left eye, right eye, nose, left mouth, right mouth) — needed to recognise people.
     */
    suspend fun find(bmp: Bitmap, landmarks: Boolean = false): List<FoundFace> {
        val detector = if (landmarks) withLandmarks else fast
        val faces: List<Face> = suspendCancellableCoroutine { cont ->
            detector.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { cont.resumeWithException(it) }
        }
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        return faces.map { f ->
            val b = f.boundingBox
            val points = if (!landmarks) emptyList() else listOf(
                FaceLandmark.LEFT_EYE, FaceLandmark.RIGHT_EYE, FaceLandmark.NOSE_BASE,
                FaceLandmark.MOUTH_LEFT, FaceLandmark.MOUTH_RIGHT,
            ).mapNotNull { type -> f.getLandmark(type)?.position }
            FoundFace(
                RectF(
                    (b.left / w).coerceIn(0f, 1f), (b.top / h).coerceIn(0f, 1f),
                    (b.right / w).coerceIn(0f, 1f), (b.bottom / h).coerceIn(0f, 1f),
                ),
                if (points.size == 5) points else emptyList(),
            )
        }.sortedBy { it.box.left }
    }

    /**
     * Blurs (or pixelates) the given face areas. Boxes are 0..1 of the picture; each is
     * grown a little and blurred inside an oval so it looks natural.
     */
    fun blur(src: Bitmap, boxes: List<RectF>, pixelate: Boolean): Bitmap {
        if (boxes.isEmpty()) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = !pixelate }
        for (n in boxes) {
            val bw = (n.right - n.left) * src.width
            val bh = (n.bottom - n.top) * src.height
            val grow = 0.18f
            val r = Rect(
                ((n.left * src.width) - bw * grow).toInt().coerceAtLeast(0),
                ((n.top * src.height) - bh * grow * 1.3f).toInt().coerceAtLeast(0),
                ((n.right * src.width) + bw * grow).toInt().coerceAtMost(src.width),
                ((n.bottom * src.height) + bh * grow).toInt().coerceAtMost(src.height),
            )
            if (r.width() < 4 || r.height() < 4) continue
            val region = Bitmap.createBitmap(src, r.left, r.top, r.width(), r.height())
            val cells = if (pixelate) 10 else 6
            val sw = cells.coerceAtMost(r.width())
            val sh = (cells * r.height() / r.width().toFloat()).toInt().coerceIn(1, r.height())
            var small = Bitmap.createScaledBitmap(region, sw, sh, !pixelate)
            if (!pixelate) {
                // Scale up in steps so the blur is smooth rather than blocky.
                small = Bitmap.createScaledBitmap(small, sw * 4, sh * 4, true)
            }
            val back = Bitmap.createScaledBitmap(small, r.width(), r.height(), !pixelate)
            canvas.save()
            val clip = Path().apply {
                if (pixelate) addRect(RectF(r), Path.Direction.CW) else addOval(RectF(r), Path.Direction.CW)
            }
            canvas.clipPath(clip)
            canvas.drawBitmap(back, r.left.toFloat(), r.top.toFloat(), paint)
            canvas.restore()

        }
        return out
    }
}
