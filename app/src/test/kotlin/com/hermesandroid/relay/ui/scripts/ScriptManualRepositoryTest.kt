package com.hermesandroid.relay.ui.scripts

import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScriptManualRepositoryTest {
    @get:Rule val temp = TemporaryFolder()
    private val id = "jc-bd"
    private val first = "0123456789abcdef.png"
    private val second = "1111111111111111.png"
    private val third = "2222222222222222.png"
    private var version = "v1"
    private var offline = false
    private var failAsset = false
    private val calls = mutableListOf<String>()

    private fun repository() = ScriptManualRepository(
        temp.root,
        fetchMeta = {
            calls.add("meta/$it")
            if (offline) throw IOException("offline")
            """{"version":"$version"}"""
        },
        fetchDoc = {
            calls.add("doc/$it")
            """{"scriptId":"$it","version":"$version","future":true,
                "steps":[{"children":[{"then":[{"images":[{"asset":"$first"}]}],
                    "else":[{"images":[{"asset":"$second"}]}]}]}],
                "pages":{"home":{"checks":[{"asset":"$first"},{}],"schematic":"$third"}}}"""
        },
        fetchAsset = {
            calls.add(it)
            if (failAsset) throw IOException("asset unavailable")
            it.toByteArray()
        },
    )

    @Test
    fun firstLoadPersistsDocumentAndDistinctAssets() = runTest {
        val repo = repository()
        val result = repo.load(id)
        assertFalse(result.stale)
        assertEquals("v1", result.manual?.version)
        assertEquals(listOf("meta/$id", "doc/$id", first, second, third), calls)
        assertTrue(File(temp.root, "$id/manual.json").isFile)
        for (asset in listOf(first, second, third)) {
            assertArrayEquals(asset.toByteArray(), repo.assetFile(id, asset).readBytes())
        }
    }

    @Test
    fun sameVersionOnlyRequestsMeta() = runTest {
        val original = repository().load(id)
        calls.clear()
        assertEquals(original, repository().load(id))
        assertEquals(listOf("meta/$id"), calls)
    }

    @Test
    fun versionChangeReusesExistingAssetsAndDownloadsMissingOnes() = runTest {
        val repo = repository()
        repo.load(id)
        calls.clear()
        assertTrue(repo.assetFile(id, second).delete())
        version = "v2"
        assertEquals("v2", repo.load(id).manual?.version)
        assertEquals(listOf("meta/$id", "doc/$id", second), calls)
        offline = true
        assertEquals("v2", repository().load(id).manual?.version)
    }

    @Test
    fun offlineUsesStaleDocument() = runTest {
        val original = repository().load(id)
        offline = true
        val fallback = repository().load(id)
        assertTrue(fallback.stale)
        assertEquals(original.manual, fallback.manual)
    }

    @Test
    fun offlineWithoutCacheHasError() = runTest {
        offline = true
        val result = repository().load(id)
        assertNull(result.manual)
        assertFalse(result.error.isNullOrBlank())
    }

    @Test
    fun failedAssetDownloadPreservesPreviousVersion() = runTest {
        val repo = repository()
        repo.load(id)
        version = "v2"
        assertTrue(repo.assetFile(id, first).delete())
        failAsset = true
        assertTrue(repo.load(id).stale)
        offline = true
        assertEquals("v1", repository().load(id).manual?.version)
    }
}
