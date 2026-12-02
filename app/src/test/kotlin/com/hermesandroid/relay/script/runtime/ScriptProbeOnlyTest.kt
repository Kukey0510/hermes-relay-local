package com.hermesandroid.relay.script.runtime

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptProbeOnlyTest {

    @Test fun omittedOnlyDefaultsToEmptyAndIsNotSerialized() {
        val step = Json.decodeFromString<ScriptStep>(
            """{"op":"probe","expect":"jc_home","timeout_ms":5000}""") as ScriptStep.Probe
        assertTrue(step.only.isEmpty())
        assertFalse(Json.encodeToString(ScriptStepSerializer, step).contains("\"only\""))
    }

    @Test fun onlyListRoundTrips() {
        val source = """{"op":"probe","expect":"jc_sortie","timeout_ms":8000,"game":"jc","only":["jc_sortie","jc_home","jc_notice"]}"""
        val step = Json.decodeFromString<ScriptStep>(source) as ScriptStep.Probe
        assertEquals(listOf("jc_sortie", "jc_home", "jc_notice"), step.only)
        val encoded = Json.encodeToString(ScriptStepSerializer, step)
        assertEquals(step, Json.decodeFromString<ScriptStep>(encoded))
    }

    @Test fun invalidOnlyIsRejected() {
        for (field in listOf(
            """"only":"jc_home"""",
            """"only":null""",
            """"only":[1]""",
            """"only":[true]""",
            """"only":{"a":1}""",
            """"only":["bad.page"]""",
            """"only":["a b"]""",
            """"only":["a/b"]""",
            """"only":["${"a".repeat(65)}"]""",
            """"only":[${(1..33).joinToString(",") { "\"jc_home\"" }}]""",
        )) {
            val error = runCatching {
                Json.decodeFromString<ScriptStep>("""{"op":"probe","expect":"home",$field}""")
            }.exceptionOrNull()
            assertTrue("expected failure for $field", error != null)
        }
    }

    @Test fun onlyBoundariesAreAccepted() {
        val maxEntries = (1..32).joinToString(",") { "\"jc_home\"" }
        assertTrue(runCatching {
            Json.decodeFromString<ScriptStep>("""{"op":"probe","expect":"home","only":[$maxEntries]}""")
        }.isSuccess)
        assertTrue(runCatching {
            Json.decodeFromString<ScriptStep>("""{"op":"probe","expect":"home","only":["${"a".repeat(64)}"]}""")
        }.isSuccess)
        // 空字符串与路由的 {0,64} 一致，算合法
        assertTrue(runCatching {
            Json.decodeFromString<ScriptStep>("""{"op":"probe","expect":"home","only":[""]}""")
        }.isSuccess)
    }

    @Test fun pageOnlySharesTheSameValidation() {
        val error = runCatching {
            Json.decodeFromString<ScriptStep>("""{"op":"page","as":"cur","only":["bad.page"]}""")
        }.exceptionOrNull()
        assertTrue("page.only must reject invalid entries too", error != null)
    }

    @Test fun runnerForwardsOnlyToAccess() = runTest {
        val access = Access()
        val step = ScriptStep.Probe("jc_arena", 5_000, only = listOf("jc_arena", "jc_prep"))
        val result = ScriptRunner().run(RuntimeScript("probe", listOf("game.pkg"), listOf(step)), access)
        assertTrue(result.success)
        assertEquals(listOf("jc_arena", "jc_prep"), access.lastOnly)
    }

    private class Access : ScriptAccess {
        var lastOnly: List<String>? = null
        override fun foregroundPackage() = "game.pkg"
        override fun foregroundPackageFromWindows() = foregroundPackage()
        override suspend fun frameSize(): Pair<Int, Int>? = null
        override fun screenSize() = 2460 to 1080
        override suspend fun tap(x: Int, y: Int) = true
        override suspend fun tapText(text: String) = true
        override suspend fun read(field: String): String? = null
        override suspend fun probe(expect: String, timeoutMs: Long) = probe(expect, timeoutMs, null, emptyList())
        override suspend fun probe(expect: String, timeoutMs: Long, game: String?, only: List<String>): Boolean {
            lastOnly = only
            return true
        }
    }
}
