package com.axiomlabs.hermesrelay.localvision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OcrPageDetectionTest {
    private val area = Rect(1020, 880, 412, 110)
    private val image = RgbImage(1, 1, intArrayOf(0))
    private val templates = object : TemplateLoader {
        override fun load(name: String): GrayImage? = error("No template expected")
    }

    @Test fun parsesOcrCheckWithExplicitAndDefaultMinimum() {
        assertEquals(
            OcrPageCheck(area, listOf("前往活动"), 0.6),
            parseCheck("""{"type":"ocr","area":[1020,880,412,110],"expect":["前往活动"],"min":0.6}"""),
        )
        assertEquals(
            OcrPageCheck(area, listOf("前往活动"), 0.5),
            parseCheck("""{"type":"ocr","area":[1020,880,412,110],"expect":["前往活动"]}"""),
        )
    }

    @Test fun rejectsMalformedOcrChecks() {
        for (check in listOf(
            """{"type":"ocr","expect":["前往活动"]}""",
            """{"type":"ocr","area":[1020,880,412],"expect":["前往活动"]}""",
            """{"type":"ocr","area":[1020,880,412.0,110],"expect":["前往活动"]}""",
            """{"type":"ocr","area":[2147483648,880,412,110],"expect":["前往活动"]}""",
            """{"type":"ocr","area":[1020,880,412,110]}""",
            """{"type":"ocr","area":[1020,880,412,110],"expect":"前往活动"}""",
            """{"type":"ocr","area":[1020,880,412,110],"expect":[42]}""",
            """{"type":"ocr","area":[1020,880,412,110],"expect":[]}""",
            """{"type":"ocr","area":[1020,880,412,110],"expect":["["]}""",
        )) {
            val error = assertThrows(IllegalArgumentException::class.java) { parseCheck(check) }
            assertEquals(check, "Invalid pages JSON", error.message)
        }
    }

    @Test fun matchesAnyPatternAndLineAtOrAboveTheMinimum() {
        val spec = spec(OcrPageCheck(area, listOf("^领取奖励$", "前.活动"), 0.5))
        var lines = listOf(OcrLine("活动公告", 0.95f), OcrLine("点击前往活动继续", 0.5f))
        val ocr = OcrEngine { img, rect ->
            assertEquals(image, img)
            assertEquals(area, rect)
            lines
        }
        val detector = PageDetector(spec, templates, ocr = ocr)
        assertEquals("bb_event", detector.detect(image))

        lines = listOf(OcrLine("活动公告", 0.95f), OcrLine("前往活动", 0.49f))
        assertEquals("other", detector.detect(image))

        lines = listOf(OcrLine("点击领取奖励", 0.95f))
        assertEquals("other", detector.detect(image))

        lines = listOf(OcrLine("领取奖励", 0.95f))
        assertEquals("bb_event", detector.detect(image))
    }

    @Test fun absentEngineAndEmptyReadsAllowLaterChecksToMatch() {
        val spec = PageSpec(linkedMapOf(
            "bb_event" to Page(listOf(OcrPageCheck(area, listOf("前往活动")))),
            "color" to Page(listOf(ColorPageCheck(Rect(0, 0, 1, 1), intArrayOf(0, 0, 0), 0))),
        ))
        assertEquals("color", PageDetector(spec, templates).detect(image))
        assertEquals("color", PageDetector(spec, templates, ocr = OcrEngine { _, _ -> emptyList() }).detect(image))
    }

    private fun parseCheck(check: String): PageCheck =
        PageSpecParser.parse("""{"pages":{"bb_event":{"checks":[$check]}}}""")
            .pages.getValue("bb_event").checks.single()

    private fun spec(check: OcrPageCheck) = PageSpec(mapOf("bb_event" to Page(listOf(check))))
}
