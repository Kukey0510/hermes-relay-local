package com.hermesandroid.relay.accessibility

import com.hermesandroid.relay.network.upstream.models.MaterialAnnotation
import kotlin.math.abs
import kotlin.math.roundToInt

internal class MaterialImageFit(
    private val imageWidth: Int,
    private val imageHeight: Int,
    viewWidth: Int,
    viewHeight: Int,
) {
    val scale = minOf(viewWidth.toFloat() / imageWidth, viewHeight.toFloat() / imageHeight)
    val offsetX = (viewWidth - imageWidth * scale) / 2
    val offsetY = (viewHeight - imageHeight * scale) / 2

    fun toImage(x: Float, y: Float) = MaterialAnnotation.Point(
        ((x - offsetX) / scale).roundToInt().coerceIn(0, imageWidth - 1),
        ((y - offsetY) / scale).roundToInt().coerceIn(0, imageHeight - 1),
    )

    fun displayX(x: Int): Float = offsetX + x * scale
    fun displayY(y: Int): Float = offsetY + y * scale
}

internal fun materialRect(
    first: MaterialAnnotation.Point,
    second: MaterialAnnotation.Point,
): MaterialAnnotation.Rect? {
    val w = abs(second.x - first.x)
    val h = abs(second.y - first.y)
    if (w == 0 || h == 0) return null
    return MaterialAnnotation.Rect(minOf(first.x, second.x), minOf(first.y, second.y), w, h)
}

private val invalidShotNameChars = Regex("[^A-Za-z0-9\u4e00-\u9fff_-]")

internal fun normalizeMaterialShotName(raw: String, fallback: String): String =
    raw.trim()
        .map { if (it.isWhitespace()) '_' else it }
        .joinToString("")
        .replace(invalidShotNameChars, "")
        .take(64)
        .ifEmpty { fallback }

internal fun materialDragRect(
    start: MaterialAnnotation.Point,
    end: MaterialAnnotation.Point,
    distance: Float,
    touchSlop: Float,
): MaterialAnnotation.Rect? = if (distance > touchSlop) materialRect(start, end) else null
