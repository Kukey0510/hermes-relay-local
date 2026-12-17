package com.axiomlabs.hermesrelay.localvision

import java.nio.FloatBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrPostProcessingTest {
    @Test fun greedilyDecodesCtcAndAveragesOnlyEmittedCharacters() {
        val scores = FloatBuffer.wrap(floatArrayOf(
            0.01f, 0.70f, 0.29f,
            0.01f, 0.98f, 0.01f,
            0.99f, 0.00f, 0.01f,
            0.10f, 0.80f, 0.10f,
            0.05f, 0.05f, 0.90f,
            0.01f, 0.01f, 0.98f,
        ))
        val line = decodeCtc(scores, listOf("", "前", "往"))
        assertEquals("前前往", line.text)
        assertEquals(0.8f, line.score, 0.000001f)
    }

    @Test fun allBlankStepsDecodeToAnEmptyLine() {
        val scores = FloatBuffer.wrap(floatArrayOf(0.9f, 0.1f, 0.8f, 0.2f))
        assertEquals(OcrLine("", 0f), decodeCtc(scores, listOf("", "前")))
    }

    @Test fun dbFiltersWeakBoxesAndUnclipsTextAfterDilation() {
        val width = 24
        val height = 20
        val scores = FloatArray(width * height)
        for (y in 3..7) for (x in 6..15) scores[y * width + x] = 0.9f
        for (y in 12..16) for (x in 6..15) scores[y * width + x] = 0.4f

        assertEquals(
            listOf(Rect(3, 0, 16, 11)),
            dbTextBoxes(FloatBuffer.wrap(scores), width, height, width, height),
        )
    }
}
