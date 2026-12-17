package com.axiomlabs.hermesrelay.localvision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PageDetectorTest {
    private val image = RgbImage(1, 1, intArrayOf(0xff0000))
    private val matchingPage = Page(listOf(ColorPageCheck(Rect(0, 0, 1, 1), intArrayOf(255, 0, 0), 0)))
    private val detector = PageDetector(
        PageSpec(linkedMapOf("A" to matchingPage, "B" to matchingPage)),
        object : TemplateLoader {
            override fun load(name: String): GrayImage? = null
        },
    )

    @Test fun onlyConsidersIncludedPages() {
        assertEquals("B", detector.detect(image, only = setOf("B")))
        assertEquals("A", detector.detect(image, only = linkedSetOf("B", "A")))
    }

    @Test fun emptyWhitelistKeepsSpecOrder() {
        assertEquals("A", detector.detect(image))
        assertEquals("A", detector.detect(image, only = emptySet()))
    }

    @Test fun unknownPageKeysReturnOther() {
        assertEquals("other", detector.detect(image, only = setOf("unknown")))
    }

    @Test fun expiryStartsTheDayAfterTheSpecifiedLocalDate() {
        val today = "2026-12-17"
        assertFalse(isPageExpired(null, today))
        assertFalse(isPageExpired("", today))
        assertFalse(isPageExpired("2026-12-17", today))
        assertFalse(isPageExpired("2026-12-18", today))
        assertTrue(isPageExpired("2026-12-16", today))
    }

    @Test fun parsesOptionalExpiryWithoutChangingPageChecksOrDetection() {
        val checks = """[{"type":"color","area":[0,0,1,1],"expect":[255,0,0],"tol":0}]"""
        val spec = PageSpecParser.parse("""{"pages":{
            "A":{"checks":$checks,"expires_at":"2020-02-29"},"B":{"checks":$checks}
        }}""")
        assertEquals(matchingPage.copy(expiresAt = "2020-02-29"), spec.pages.getValue("A"))
        assertEquals(matchingPage, spec.pages.getValue("B"))

        val detector = PageDetector(spec, object : TemplateLoader {
            override fun load(name: String): GrayImage? = null
        })
        assertEquals("A", detector.detect(image))
        assertEquals("2020-02-29", detector.detectMatch(image, emptySet())?.value?.expiresAt)
        assertEquals("B", detector.detect(image, only = setOf("B")))
        assertNull(detector.detectMatch(image, setOf("unknown")))
    }

    @Test fun rejectsInvalidExpiryValues() {
        for (value in listOf("null", "20261217", "\"\"", "\"2026-2-17\"", "\"2026-02-29\"", "\"2026-13-01\"")) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                PageSpecParser.parse("""{"pages":{"A":{"checks":[],"expires_at":$value}}}""")
            }
            assertEquals("Invalid pages JSON", error.message)
        }
    }
}
