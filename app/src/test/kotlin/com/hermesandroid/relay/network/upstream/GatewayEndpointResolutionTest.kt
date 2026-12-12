package com.hermesandroid.relay.network.upstream

import org.junit.Assert.assertEquals
import org.junit.Test

class GatewayEndpointResolutionTest {
    private val caps = ServerCapabilities(
        sessionsApi = true, sessionsChatStream = true, runs = true,
        portable = true, healthy = true,
    )

    @Test
    fun `ready websocket preserves every preference`() {
        listOf("auto", "gateway", "sessions", "completions", "runs").forEach { pick ->
            assertEquals(
                if (pick == "auto") "gateway" else pick,
                resolveStreamingEndpointPreference(pick, GatewayAvailability.Ready, caps),
            )
        }
    }

    @Test
    fun `reachable sessions API uses runs without websocket for either owner`() {
        GatewayAvailability.entries.filter { it != GatewayAvailability.Ready }.forEach { availability ->
            listOf(true, false).forEach { gatewayOwned ->
                listOf("auto", "gateway", "sessions", "completions", "runs").forEach { pick ->
                    assertEquals(
                        "runs",
                        resolveStreamingEndpointPreference(pick, availability, caps, gatewayOwned),
                    )
                }
            }
        }
    }

    @Test
    fun `REST sessions availability does not require runs advertisement`() {
        assertEquals(
            "runs",
            resolveStreamingEndpointPreference("auto", GatewayAvailability.Unsupported, caps.copy(runs = false)),
        )
    }

    @Test
    fun `unreachable API retains existing route`() {
        assertEquals(
            "gateway",
            resolveStreamingEndpointPreference("auto", GatewayAvailability.Unreachable, ServerCapabilities.DISCONNECTED),
        )
        assertEquals(
            "completions",
            resolveStreamingEndpointPreference(
                "auto", GatewayAvailability.Unreachable,
                caps.copy(sessionsApi = false, sessionsChatStream = false), gatewayOwned = false,
            ),
        )
    }
}
