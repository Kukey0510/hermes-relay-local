package com.axiomlabs.hermesrelay.localvision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.round

internal data class OcrLine(val text: String, val score: Float)

internal class OcrEngine(private val readLines: (RgbImage, Rect) -> List<OcrLine>) {
    constructor(context: Context) : this(PaddleOcr(context.applicationContext)::recognize)

    /** Recognizes the area in source image coordinates and returns lines from top to bottom. */
    fun recognize(img: RgbImage, area: Rect): List<OcrLine> = readLines(img, area)
}

private class PaddleOcr(private val context: Context) {
    private val models by lazy { loadModels(context) }

    fun recognize(img: RgbImage, area: Rect): List<OcrLine> {
        if (area.w <= 0 || area.h <= 0 || area.x < 0 || area.y < 0 ||
            area.x.toLong() + area.w > img.width || area.y.toLong() + area.h > img.height
        ) return emptyList()
        val sessions = models ?: return emptyList()

        return try {
            val roi = Bitmap.createBitmap(area.w, area.h, Bitmap.Config.ARGB_8888)
            try {
                val row = IntArray(area.w)
                for (y in 0 until area.h) {
                    val offset = (area.y + y) * img.width + area.x
                    for (x in row.indices) row[x] = img.rgb[offset + x] or Color.BLACK
                    roi.setPixels(row, 0, area.w, 0, y, area.w, 1)
                }
                roi.withDetectionPreprocessing { prepared ->
                    detectText(sessions, prepared).mapNotNull { box ->
                        prepared.withTextCrop(box) { crop -> recognizeText(sessions, crop) }
                            .takeIf { it.text.isNotEmpty() }
                    }
                }
            } finally {
                roi.recycle()
            }
        } catch (error: Exception) {
            Log.w(TAG, "OCR inference failed", error)
            emptyList()
        }
    }

    private fun detectText(models: Models, img: Bitmap): List<Rect> {
        val targetScale = maxOf(1.0, 736.0 / minOf(img.width, img.height))
        // Keep very narrow ROIs within the long side of a normal 8:1 detector input.
        val scale = minOf(targetScale, 5888.0 / maxOf(img.width, img.height))
        val width = scaledSide(img.width, scale)
        val height = scaledSide(img.height, scale)
        val input = img.withScaledBitmap(width, height) { it.normalizedBgr() }
        return runModel(models.env, models.det, DET_OUTPUT, input, width, height) { output ->
            val shape = output.info.shape
            check(shape.size == 4 && shape[0] == 1L && shape[1] == 1L)
            dbTextBoxes(output.floatBuffer, shape[3].toInt(), shape[2].toInt(), img.width, img.height)
        }
    }

    private fun recognizeText(models: Models, img: Bitmap): OcrLine {
        val resizedWidth = ceil(REC_HEIGHT.toDouble() * img.width / img.height).toInt().coerceIn(1, REC_WIDTH)
        val input = img.withScaledBitmap(resizedWidth, REC_HEIGHT) { it.normalizedBgr(REC_WIDTH) }
        return runModel(models.env, models.rec, REC_OUTPUT, input, REC_WIDTH, REC_HEIGHT) { output ->
            val shape = output.info.shape
            check(shape.size == 3 && shape[0] == 1L && shape[2] == models.alphabet.size.toLong())
            decodeCtc(output.floatBuffer, models.alphabet)
        }
    }

    private data class Models(
        val env: OrtEnvironment,
        val det: OrtSession,
        val rec: OrtSession,
        val alphabet: List<String>,
    )

    companion object {
        private const val TAG = "LocalVisionOcr"
        private const val DET_OUTPUT = "sigmoid_0.tmp_0"
        private const val REC_OUTPUT = "softmax_11.tmp_0"
        private const val REC_HEIGHT = 48
        private const val REC_WIDTH = 320
        private const val REC_CLASSES = 6625

        // Keep the native sessions for the app process, including across spec reloads.
        private var loadedModels: Models? = null

        @Synchronized
        private fun loadModels(context: Context): Models? {
            loadedModels?.let { return it }
            return runCatching {
                val env = OrtEnvironment.getEnvironment()
                OrtSession.SessionOptions().use { options ->
                    val det = env.createSession(context.assets.open("ocr/det.onnx").use { it.readBytes() }, options)
                    try {
                        val rec = env.createSession(context.assets.open("ocr/rec.onnx").use { it.readBytes() }, options)
                        try {
                            val characters = checkNotNull(rec.metadata.customMetadata["character"])
                                .removeSuffix("\r\n").removeSuffix("\n").lines()
                            val alphabet = listOf("") + characters + " "
                            check(alphabet.size == REC_CLASSES)
                            Models(env, det, rec, alphabet)
                        } catch (error: Throwable) {
                            rec.close()
                            throw error
                        }
                    } catch (error: Throwable) {
                        det.close()
                        throw error
                    }
                }
            }.onFailure { Log.w(TAG, "OCR models unavailable", it) }
                .getOrNull()?.also { loadedModels = it }
        }
    }
}

private fun <T> runModel(
    env: OrtEnvironment,
    session: OrtSession,
    outputName: String,
    input: FloatBuffer,
    width: Int,
    height: Int,
    readOutput: (OnnxTensor) -> T,
): T {
    val shape = longArrayOf(1, 3, height.toLong(), width.toLong())
    return OnnxTensor.createTensor(env, input, shape).use { tensor ->
        session.run(mapOf("x" to tensor), setOf(outputName)).use { result ->
            readOutput(result[0] as OnnxTensor)
        }
    }
}

private fun scaledSide(pixels: Int, scale: Double): Int =
    (round((pixels * scale).toInt() / 32.0).toInt() * 32).coerceAtLeast(32)

private inline fun <T> Bitmap.withScaledBitmap(width: Int, height: Int, block: (Bitmap) -> T): T {
    val scaled = Bitmap.createScaledBitmap(this, width, height, true)
    try {
        return block(scaled)
    } finally {
        if (scaled !== this) scaled.recycle()
    }
}

private inline fun <T> Bitmap.withDetectionPreprocessing(block: (Bitmap) -> T): T {
    val longest = maxOf(width, height)
    val shortest = minOf(width, height)
    val scale = when {
        longest > 2000 -> 2000.0 / longest
        shortest < 30 -> minOf(30.0 / shortest, 2000.0 / longest)
        else -> 1.0
    }
    val scaledWidth = if (scale == 1.0) width else scaledSide(width, scale)
    val scaledHeight = if (scale == 1.0) height else scaledSide(height, scale)
    return withScaledBitmap(scaledWidth, scaledHeight) { scaled ->
        if (scaled.height > 30 && scaled.width.toDouble() / scaled.height <= 8) {
            block(scaled)
        } else {
            val desiredHeight = maxOf(scaled.width / 8, 30) * 2
            val padding = kotlin.math.abs(desiredHeight - scaled.height) / 2
            val padded = Bitmap.createBitmap(scaled.width, scaled.height + padding * 2, Bitmap.Config.ARGB_8888)
            try {
                padded.eraseColor(Color.BLACK)
                Canvas(padded).drawBitmap(scaled, 0f, padding.toFloat(), null)
                block(padded)
            } finally {
                padded.recycle()
            }
        }
    }
}

private inline fun <T> Bitmap.withTextCrop(box: Rect, block: (Bitmap) -> T): T {
    val rotation = if (box.h >= box.w * 1.5) Matrix().apply { setRotate(-90f) } else null
    val crop = Bitmap.createBitmap(this, box.x, box.y, box.w, box.h, rotation, true)
    try {
        return block(crop)
    } finally {
        if (crop !== this) crop.recycle()
    }
}

private fun Bitmap.normalizedBgr(paddedWidth: Int = width): FloatBuffer {
    val planeSize = paddedWidth * height
    val input = ByteBuffer.allocateDirect(3 * planeSize * java.lang.Float.BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    val row = IntArray(width)
    for (y in 0 until height) {
        getPixels(row, 0, width, 0, y, width, 1)
        for (x in row.indices) {
            val color = row[x]
            val index = y * paddedWidth + x
            input.put(index, (color and 0xff) / 127.5f - 1f)
            input.put(planeSize + index, (color ushr 8 and 0xff) / 127.5f - 1f)
            input.put(2 * planeSize + index, (color ushr 16 and 0xff) / 127.5f - 1f)
        }
    }
    return input
}
