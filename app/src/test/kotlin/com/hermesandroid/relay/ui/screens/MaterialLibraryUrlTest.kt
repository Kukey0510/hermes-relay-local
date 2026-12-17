package com.hermesandroid.relay.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MaterialLibraryUrlTest {
    @Test
    fun appendsMaterialPathWithOrWithoutTrailingSlash() {
        val base = "https://hermes.example.com:9445"
        val expected = "$base/api/material"

        assertEquals(expected, materialLibraryUrl(base))
        assertEquals(expected, materialLibraryUrl("$base/"))
    }

    @Test
    fun preservesExistingBasePath() {
        assertEquals(
            "http://hermes.example.com:9445/relay/v1/api/material",
            materialLibraryUrl("http://hermes.example.com:9445/relay/v1//"),
        )
    }

    @Test
    fun omitsUserInfoQueryAndFragmentFromPageUrl() {
        assertEquals(
            "https://hermes.example.com/relay/api/material",
            materialLibraryUrl("https://user:password@hermes.example.com/relay/?token=example#old"),
        )
    }

    @Test
    fun rejectsInvalidOrNonHttpBaseUrls() {
        assertNull(materialLibraryUrl(""))
        assertNull(materialLibraryUrl("file:///sdcard"))
    }
}
