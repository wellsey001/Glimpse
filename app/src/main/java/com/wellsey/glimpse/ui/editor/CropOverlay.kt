package com.wellsey.glimpse.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private const val MIN_SIZE = 0.08f

/** Which part of the crop frame is being dragged. */
private enum class Handle(val left: Boolean, val top: Boolean, val right: Boolean, val bottom: Boolean) {
    TopLeft(true, true, false, false), Top(false, true, false, false), TopRight(false, true, true, false),
    Right(false, false, true, false), BottomRight(false, false, true, true), Bottom(false, false, false, true),
    BottomLeft(true, false, false, true), Left(true, false, false, false),
    Move(false, false, false, false);

    val isCorner get() = (left || right) && (top || bottom)
}

/** Where a [imageSize] image sits inside a [box] when drawn with ContentScale.Fit. */
fun fitRect(box: IntSize, imageSize: IntSize): Rect {
    if (box.width == 0 || box.height == 0 || imageSize.width == 0 || imageSize.height == 0) return Rect.Zero
    val s = min(box.width.toFloat() / imageSize.width, box.height.toFloat() / imageSize.height)
    val w = imageSize.width * s
    val h = imageSize.height * s
    val left = (box.width - w) / 2f
    val top = (box.height - h) / 2f
    return Rect(left, top, left + w, top + h)
}

/** Largest centred crop with the given width/height [ratio] (in pixels). */
fun cropForAspect(ratio: Float?, imageSize: IntSize): Rect {
    if (ratio == null || imageSize.width == 0 || imageSize.height == 0) return FULL_RECT
    val rn = ratio * imageSize.height / imageSize.width // ratio in normalised units
    var w = 1f
    var h = 1f / rn
    if (h > 1f) {
        h = 1f
        w = rn
    }
    val l = (1f - w) / 2f
    val t = (1f - h) / 2f
    return Rect(l, t, l + w, t + h)
}

/**
 * Draggable crop frame. Drag any corner or side to resize (you don't have to hit it exactly:
 * the nearest handle within a finger's width is picked), or drag inside to move it.
 * [aspect] (width / height in pixels) locks the shape when set.
 *
 * The handles are kept clear of Android's back gesture, so dragging a side that sits near
 * the edge of the screen resizes the crop instead of leaving the editor.
 */
@Composable
fun CropOverlay(
    imageSize: IntSize,
    crop: Rect,
    aspect: Float?,
    onCropChange: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentCrop by rememberUpdatedState(crop)
    val currentAspect by rememberUpdatedState(aspect)
    val onChange by rememberUpdatedState(onCropChange)
    var box by remember { mutableStateOf(IntSize.Zero) }
    var active by remember { mutableStateOf<Handle?>(null) }
    val density = LocalDensity.current
    val touch = with(density) { 36.dp.toPx() }
    val exclusion = with(density) { 56.dp.toPx() }

    val img = fitRect(box, imageSize)
    val c = toScreen(crop, img)

    // Tell Android not to treat drags on the left/right handles as "back" gestures.
    // (Android allows this for up to 200dp of each screen edge, so only the handles are excluded.)
    fun handleArea(x: Float, y: Float) = Rect(x - exclusion / 2, y - exclusion / 2, x + exclusion / 2, y + exclusion / 2)

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { box = it }
            .systemGestureExclusion { handleArea(c.left, c.top) }
            .systemGestureExclusion { handleArea(c.left, c.center.y) }
            .systemGestureExclusion { handleArea(c.left, c.bottom) }
            .systemGestureExclusion { handleArea(c.right, c.top) }
            .systemGestureExclusion { handleArea(c.right, c.center.y) }
            .systemGestureExclusion { handleArea(c.right, c.bottom) }
            .pointerInput(imageSize) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val frame = fitRect(size, imageSize)
                    if (frame.width <= 0f) return@awaitEachGesture
                    val handle = pick(down.position, toScreen(currentCrop, frame), touch) ?: return@awaitEachGesture
                    active = handle
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val d = change.positionChange()
                        if (d != Offset.Zero) {
                            change.consume()
                            val dx = d.x / frame.width
                            val dy = d.y / frame.height
                            val ratio = currentAspect?.let { it * imageSize.height / imageSize.width }
                            onChange(
                                if (handle == Handle.Move) moveRect(currentCrop, dx, dy)
                                else resizeRect(currentCrop, handle, dx, dy, ratio)
                            )
                        }
                    }
                    active = null
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (img == Rect.Zero) return@Canvas

            // Dim everything outside the crop.
            val hole = Path().apply { addRect(c) }
            clipPath(hole, clipOp = ClipOp.Difference) {
                drawRect(Color(0x99000000), topLeft = img.topLeft, size = img.size)
            }
            // Frame and rule-of-thirds guides.
            drawRect(Color.White, topLeft = c.topLeft, size = c.size, style = Stroke(1.5.dp.toPx()))
            val guide = Color.White.copy(alpha = if (active != null) 0.7f else 0.4f)
            for (i in 1..2) {
                val x = c.left + c.width * i / 3f
                val y = c.top + c.height * i / 3f
                drawLine(guide, Offset(x, c.top), Offset(x, c.bottom), 1.dp.toPx())
                drawLine(guide, Offset(c.left, y), Offset(c.right, y), 1.dp.toPx())
            }

            val w = 5.dp.toPx()
            val len = 22.dp.toPx()
            fun color(h: Handle) = if (active == h) Color(0xFFFFD54F) else Color.White
            // Corners
            for ((h, corner, dir) in listOf(
                Triple(Handle.TopLeft, c.topLeft, Offset(1f, 1f)),
                Triple(Handle.TopRight, c.topRight, Offset(-1f, 1f)),
                Triple(Handle.BottomLeft, c.bottomLeft, Offset(1f, -1f)),
                Triple(Handle.BottomRight, c.bottomRight, Offset(-1f, -1f)),
            )) {
                drawLine(color(h), corner, corner + Offset(len * dir.x, 0f), w, StrokeCap.Round)
                drawLine(color(h), corner, corner + Offset(0f, len * dir.y), w, StrokeCap.Round)
            }
            // Sides: short bars in the middle of each edge
            val half = 14.dp.toPx()
            val mid = c.center
            drawLine(color(Handle.Top), Offset(mid.x - half, c.top), Offset(mid.x + half, c.top), w, StrokeCap.Round)
            drawLine(color(Handle.Bottom), Offset(mid.x - half, c.bottom), Offset(mid.x + half, c.bottom), w, StrokeCap.Round)
            drawLine(color(Handle.Left), Offset(c.left, mid.y - half), Offset(c.left, mid.y + half), w, StrokeCap.Round)
            drawLine(color(Handle.Right), Offset(c.right, mid.y - half), Offset(c.right, mid.y + half), w, StrokeCap.Round)
        }
    }
}

/**
 * Picks the handle under the finger: the nearest corner, else the nearest side, within [touch]
 * pixels; anywhere inside the frame moves it.
 */
private fun pick(p: Offset, c: Rect, touch: Float): Handle? {
    val corners = listOf(
        Handle.TopLeft to c.topLeft, Handle.TopRight to c.topRight,
        Handle.BottomLeft to c.bottomLeft, Handle.BottomRight to c.bottomRight,
    )
    corners.minByOrNull { (_, q) -> hypot(p.x - q.x, p.y - q.y) }?.let { (h, q) ->
        if (hypot(p.x - q.x, p.y - q.y) <= touch * 1.3f) return h
    }
    val withinX = p.x in (c.left - touch)..(c.right + touch)
    val withinY = p.y in (c.top - touch)..(c.bottom + touch)
    val sides = listOfNotNull(
        if (withinX) Handle.Top to abs(p.y - c.top) else null,
        if (withinX) Handle.Bottom to abs(p.y - c.bottom) else null,
        if (withinY) Handle.Left to abs(p.x - c.left) else null,
        if (withinY) Handle.Right to abs(p.x - c.right) else null,
    )
    sides.minByOrNull { it.second }?.let { (h, d) -> if (d <= touch) return h }
    return if (c.contains(p)) Handle.Move else null
}

private fun toScreen(n: Rect, img: Rect) = Rect(
    img.left + n.left * img.width,
    img.top + n.top * img.height,
    img.left + n.right * img.width,
    img.top + n.bottom * img.height,
)

private fun moveRect(c: Rect, dx: Float, dy: Float): Rect {
    val nx = (c.left + dx).coerceIn(0f, 1f - c.width)
    val ny = (c.top + dy).coerceIn(0f, 1f - c.height)
    return Rect(Offset(nx, ny), Size(c.width, c.height))
}

private fun resizeRect(c: Rect, h: Handle, dx: Float, dy: Float, ratio: Float?): Rect {
    if (ratio == null) {
        var l = c.left
        var t = c.top
        var r = c.right
        var b = c.bottom
        if (h.left) l = (l + dx).coerceIn(0f, r - MIN_SIZE)
        if (h.right) r = (r + dx).coerceIn(l + MIN_SIZE, 1f)
        if (h.top) t = (t + dy).coerceIn(0f, b - MIN_SIZE)
        if (h.bottom) b = (b + dy).coerceIn(t + MIN_SIZE, 1f)
        return Rect(l, t, r, b)
    }

    // Shape locked. Corners keep the opposite corner fixed; sides keep the opposite side
    // fixed and grow evenly around the middle of the other direction.
    val drive = when {
        h.isCorner -> {
            val wx = if (h.left) -dx else dx
            val wy = (if (h.top) -dy else dy) * ratio
            if (abs(wx) >= abs(wy)) wx else wy
        }
        h.left -> -dx
        h.right -> dx
        h.top -> -dy * ratio
        else -> dy * ratio
    }
    var w = (c.width + drive).coerceAtLeast(MIN_SIZE)
    var hgt = w / ratio

    val ax = when { h.left -> c.right; h.right -> c.left; else -> c.center.x }
    val ay = when { h.top -> c.bottom; h.bottom -> c.top; else -> c.center.y }
    val maxW = when { h.left -> ax; h.right -> 1f - ax; else -> 2 * min(ax, 1f - ax) }
    val maxH = when { h.top -> ay; h.bottom -> 1f - ay; else -> 2 * min(ay, 1f - ay) }
    if (w > maxW) { w = maxW; hgt = w / ratio }
    if (hgt > maxH) { hgt = maxH; w = hgt * ratio }

    val l = when { h.left -> ax - w; h.right -> ax; else -> ax - w / 2 }
    val t = when { h.top -> ay - hgt; h.bottom -> ay; else -> ay - hgt / 2 }
    return Rect(max(0f, l), max(0f, t), min(1f, l + w), min(1f, t + hgt))
}
