package com.axiomlabs.hermesrelay.localvision

import java.nio.FloatBuffer
import kotlin.math.roundToInt

private const val DET_THRESHOLD = 0.3f
private const val BOX_THRESHOLD = 0.5
private const val UNCLIP_RATIO = 1.6
private const val MAX_CANDIDATES = 1000

/**
 * DB post-processing for upright UI text. Use each connected component's bounding rectangle
 * for box scoring and the DB area/perimeter offset for unclip.
 */
internal fun dbTextBoxes(
    scores: FloatBuffer,
    width: Int,
    height: Int,
    imageWidth: Int,
    imageHeight: Int,
): List<Rect> {
    val mask = BooleanArray(width * height)
    for (y in 0 until height) {
        for (x in 0 until width) {
            val index = y * width + x
            if (scores[index] <= DET_THRESHOLD) continue
            // OpenCV's 2x2 dilation uses the bottom-right anchor by default.
            mask[index] = true
            if (x + 1 < width) mask[index + 1] = true
            if (y + 1 < height) {
                mask[index + width] = true
                if (x + 1 < width) mask[index + width + 1] = true
            }
        }
    }

    val queue = IntArray(mask.size)
    val boxes = mutableListOf<Rect>()
    var candidates = 0
    // Match the bottom-up order of the reference contour search before applying its cap.
    for (start in mask.indices.reversed()) {
        if (!mask[start]) continue
        if (candidates++ == MAX_CANDIDATES) break
        val bounds = componentBounds(start, mask, queue, width, height)
        if (minOf(bounds.w, bounds.h) < 3) continue

        var sum = 0.0
        for (y in bounds.y..bounds.y + bounds.h) {
            for (x in bounds.x..bounds.x + bounds.w) sum += scores[y * width + x]
        }
        val score = sum / ((bounds.w + 1) * (bounds.h + 1))
        if (score < BOX_THRESHOLD) continue

        val distance = UNCLIP_RATIO * bounds.w * bounds.h / (2.0 * (bounds.w + bounds.h))
        if (minOf(bounds.w, bounds.h) + 2 * distance < 5) continue
        val left = mapCoordinate(bounds.x - distance, width, imageWidth)
        val top = mapCoordinate(bounds.y - distance, height, imageHeight)
        val right = mapCoordinate(bounds.x + bounds.w + distance, width, imageWidth)
        val bottom = mapCoordinate(bounds.y + bounds.h + distance, height, imageHeight)
        if (right - left > 3 && bottom - top > 3) boxes += Rect(left, top, right - left, bottom - top)
    }
    return boxes.sortedWith(compareBy({ it.y }, { it.x }))
}

private fun mapCoordinate(value: Double, from: Int, to: Int): Int =
    (value * to / from).roundToInt().coerceIn(0, to - 1)

private fun componentBounds(
    start: Int,
    mask: BooleanArray,
    queue: IntArray,
    width: Int,
    height: Int,
): Rect {
    var left = start % width
    var right = left
    var top = start / width
    var bottom = top
    var read = 0
    var write = 1
    queue[0] = start
    mask[start] = false
    while (read < write) {
        val index = queue[read++]
        val x = index % width
        val y = index / width
        left = minOf(left, x)
        right = maxOf(right, x)
        top = minOf(top, y)
        bottom = maxOf(bottom, y)
        for (ny in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
            for (nx in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                val neighbor = ny * width + nx
                if (mask[neighbor]) {
                    mask[neighbor] = false
                    queue[write++] = neighbor
                }
            }
        }
    }
    return Rect(left, top, right - left, bottom - top)
}

/** The input contains one row of class scores per time step, with blank at index zero. */
internal fun decodeCtc(scores: FloatBuffer, alphabet: List<String>): OcrLine {
    val classes = alphabet.size
    require(classes > 0 && scores.remaining() % classes == 0)
    val text = StringBuilder()
    var sum = 0.0
    var count = 0
    var previous = 0
    for (offset in scores.position() until scores.limit() step classes) {
        var best = 0
        for (index in 1 until classes) {
            if (scores[offset + index] > scores[offset + best]) best = index
        }
        if (best != 0 && best != previous) {
            text.append(alphabet[best])
            sum += scores[offset + best]
            count++
        }
        previous = best
    }
    return OcrLine(text.toString(), if (count == 0) 0f else (sum / count).toFloat())
}
