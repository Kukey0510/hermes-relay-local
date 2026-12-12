package com.hermesandroid.relay.ui.components

import com.hermesandroid.relay.network.upstream.GatewayAvailability
import com.hermesandroid.relay.network.upstream.ServerCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestRunsTransportStatusTest {
    private val caps = ServerCapabilities(true, true, true, true, true)

    @Test
    fun `reachable REST API is available throughout websocket failure states`() {
        GatewayAvailability.entries.filter { it != GatewayAvailability.Ready }.forEach { availability ->
            val status = resolveChatTransportStatus("auto", availability, caps)
            assertTrue(status.available)
            assertEquals(ChatTransportTier.Runs, status.tier)
        }
    }

    @Test
    fun `ready websocket remains preferred`() {
        assertEquals(
            ChatTransportTier.Gateway,
            resolveChatTransportStatus("auto", GatewayAvailability.Ready, caps).tier,
        )
    }

    @Test
    fun `unreachable API does not report REST readiness`() {
        assertFalse(
            resolveChatTransportStatus(
                "auto", GatewayAvailability.Unsupported, ServerCapabilities.DISCONNECTED,
            ).available,
        )
    }
}
