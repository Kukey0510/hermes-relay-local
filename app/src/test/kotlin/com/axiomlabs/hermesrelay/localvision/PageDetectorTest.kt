package com.axiomlabs.hermesrelay.localvision

import org.junit.Assert.assertEquals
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
}
