package com.hermesandroid.relay.script.runtime

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptLoopUntilVarTest {
    private fun decode(until: String, times: Int = 5): ScriptStep.Loop =
        Json.decodeFromString<ScriptStep>("""{"op":"loop","times":$times,"until":$until,
            "steps":[{"op":"tap","x":1,"y":2},{"op":"incr_var","name":"round"}]}""") as ScriptStep.Loop

    private fun script(vararg steps: ScriptStep) =
        RuntimeScript("until-var", listOf("game.pkg"), steps.toList())

    @Test fun variableConditionStopsAfterTheMatchingIteration() = runTest {
        val access = Access()
        val loop = decode("""{"var":"round","equals":"3"}""")
        assertEquals(ScriptStep.VarUntil("round", "3"), loop.untilCondition)
        assertNull(loop.until)
        val result = ScriptRunner().run(script(loop), access)
        assertTrue(result.success)
        assertEquals(3, access.taps)
        assertEquals("loop_stop:until", result.logs.last().message)
        assertTrue(access.probes.isEmpty())
    }

    @Test fun falseConditionRunsAllIterations() = runTest {
        val access = Access()
        val result = ScriptRunner().run(script(decode("""{"var":"round","equals":"9"}""")), access)
        assertTrue(result.success)
        assertEquals(5, access.taps)
        assertEquals("loop_stop:times", result.logs.last().message)
        assertTrue(access.probes.isEmpty())
    }

    @Test fun initiallyTrueConditionStillRunsOneBodyBeforeChecking() = runTest {
        val access = Access()
        val result = ScriptRunner().run(script(ScriptStep.SetVar("done", "1"),
            decode("""{"var":"done","equals":"1"}""")), access)
        assertTrue(result.success)
        assertEquals(1, access.taps)
        assertEquals("loop_stop:until", result.logs.last().message)
    }

    @Test fun variableNameAndComparisonValueBothUseSubstitution() = runTest {
        val access = Access()
        val result = ScriptRunner().run(script(
            ScriptStep.SetVar("key", "round"), ScriptStep.SetVar("target", "2"),
            decode("""{"var":"${'$'}{key}","equals":"${'$'}{target}"}"""),
        ), access)
        assertTrue(result.success)
        assertEquals(2, access.taps)
        assertEquals("loop_stop:until", result.logs.last().message)
        assertTrue(access.probes.isEmpty())
    }

    @Test fun missingVariableDoesNotMatchAnEmptyComparison() = runTest {
        val access = Access()
        val result = ScriptRunner().run(script(decode("""{"var":"missing","equals":""}""", 2)), access)
        assertTrue(result.success)
        assertEquals(2, access.taps)
        assertEquals("loop_stop:times", result.logs.last().message)
    }

    @Test fun allUntilFormsRetainTheirJsonShape() {
        for (until in listOf("\"home\"", """{"page":"home","spec":"blhx"}""",
            """{"page":"home"}""", """{"var":"all_done","equals":"1"}""")) {
            val step = decode(until)
            val encoded = Json.encodeToString(ScriptStepSerializer, step)
            assertEquals(Json.parseToJsonElement(until), Json.parseToJsonElement(encoded).jsonObject["until"])
            assertEquals(step, Json.decodeFromString<ScriptStep>(encoded))
        }
        assertEquals("home", decode("\"home\"").until)
        assertNull(decode("\"home\"").untilCondition)
        assertEquals(ScriptStep.LoopUntil("home", "blhx"),
            decode("""{"page":"home","spec":"blhx"}""").untilCondition)
        assertEquals(ScriptStep.LoopUntil("home"), decode("""{"page":"home"}""").untilCondition)
    }

    @Test fun legacyFormsStillProbeAfterEachBodyAndForwardPageSpecAndTimeout() = runTest {
        for ((until, expectedSpec) in listOf("\"${'$'}{end}\"" to null,
            """{"page":"${'$'}{end}","spec":"blhx"}""" to "blhx")) {
            val access = Access(probeHitAt = 2)
            val result = ScriptRunner().run(script(ScriptStep.SetVar("end", "home"), decode(until)), access)
            assertTrue(result.success)
            assertEquals(2, access.taps)
            assertEquals(listOf("home" to expectedSpec, "home" to expectedSpec), access.probes)
            assertEquals(listOf(1_000L, 1_000L), access.probeTimeouts)
            assertEquals(listOf(1, 2), access.tapsAtProbe)
            assertEquals("loop_stop:until", result.logs.last().message)
        }
        val access = Access(probeHitAt = Int.MAX_VALUE)
        val result = ScriptRunner().run(script(decode("\"home\"", 2)), access)
        assertTrue(result.success)
        assertEquals(2, access.taps)
        assertEquals(2, access.probes.size)
        assertEquals("loop_stop:times", result.logs.last().message)
    }

    @Test fun legacyLoopUntilConstructorStillRunsWithDefaultSpec() = runTest {
        val access = Access(probeHitAt = 1)
        val result = ScriptRunner().run(script(ScriptStep.Loop(4,
            steps = listOf(ScriptStep.Tap(1, 2)), untilCondition = ScriptStep.LoopUntil("home"))), access)
        assertTrue(result.success)
        assertEquals(1, access.taps)
        assertEquals(listOf("home" to null), access.probes)
    }

    @Test fun malformedConditionsFailParsingInsteadOfBecomingEmptyConditions() {
        for (until in listOf("{}", "[]", "42", "true", """{"equals":"1"}""",
            """{"var":"done"}""", """{"var":1,"equals":"1"}""",
            """{"var":null,"equals":"1"}""", """{"var":"done","equals":1}""",
            """{"var":"done","equals":null}""", """{"var":{},"equals":"1"}""",
            """{"page":1}""", """{"page":"home","spec":false}""")) {
            assertThrows("must reject $until", RuntimeException::class.java) { decode(until) }
        }
    }

    private class Access(private val probeHitAt: Int = Int.MAX_VALUE) : ScriptAccess {
        var taps = 0
        val probes = mutableListOf<Pair<String, String?>>()
        val probeTimeouts = mutableListOf<Long>()
        val tapsAtProbe = mutableListOf<Int>()
        override fun foregroundPackage() = "game.pkg"
        override fun foregroundPackageFromWindows() = "game.pkg"
        override suspend fun frameSize(): Pair<Int, Int>? = null
        override suspend fun tap(x: Int, y: Int): Boolean { taps++; return true }
        override suspend fun tapText(text: String) = true
        override suspend fun read(field: String): String? = null
        override suspend fun probe(expect: String, timeoutMs: Long): Boolean = probe(expect, timeoutMs, null, emptyList())
        override suspend fun probe(expect: String, timeoutMs: Long, game: String?, only: List<String>): Boolean {
            probes += expect to game
            probeTimeouts += timeoutMs
            tapsAtProbe += taps
            return probes.size >= probeHitAt
        }
        override suspend fun waitMs(ms: Long) {}
    }
}
