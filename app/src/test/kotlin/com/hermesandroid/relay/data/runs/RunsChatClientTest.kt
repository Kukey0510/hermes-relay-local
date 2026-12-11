package com.hermesandroid.relay.data.runs

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RunsChatClientTest {
    private val server = MockWebServer()
    private lateinit var client: RunsChatClient

    @Before
    fun setUp() {
        server.start()
        client = RunsChatClient(server.url("/").toString(), tokenProvider = { "test-token" })
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun submitReturnsRunIdAndSendsClientMessageId() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(202).setBody("""{"run_id":"run-123"}"""))

        assertEquals("run-123", client.submit("session-1", "Hello", "msg-1").getOrThrow())

        val request = recordedRequest()
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("POST", request.method)
        assertEquals("/v1/runs", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        assertEquals("session-1", body.getValue("session_id").jsonPrimitive.content)
        assertEquals("Hello", body.getValue("message").jsonPrimitive.content)
        assertEquals("Hello", body.getValue("input").jsonPrimitive.content)
        assertEquals("msg-1", body.getValue("client_msg_id").jsonPrimitive.content)
        val metadata = body.getValue("metadata").jsonObject
        assertEquals("msg-1", metadata.getValue("client_msg_id").jsonPrimitive.content)
    }

    @Test
    fun unauthorizedSubmitReturnsStatusAndTruncatedResponseBody() = runBlocking {
        val unsigned = RunsChatClient(server.url("/").toString().trimEnd('/'), { null })
        val body = "token required " + "x".repeat(600)
        server.enqueue(MockResponse().setResponseCode(401).setBody(body))

        val result = unsigned.submit("session-1", "Hello", "msg-1")

        assertTrue(result.isFailure)
        assertEquals("HTTP 401: " + body.take(500), result.exceptionOrNull()?.message)
        assertNull(recordedRequest().getHeader("Authorization"))
    }

    @Test
    fun eventsParseSequenceTypeAndJsonPayload() = runBlocking {
        server.enqueue(
            eventStream(
                "id: 10\nevent: text.delta\ndata: {\"text\":\"Hello\"}\n\n" +
                    "id: 11\nevent: run.completed\ndata: {}\n\n",
            ),
        )

        val events = withTimeout(10_000) { client.events("run-1").toList() }

        assertEquals(listOf(10L, 11L), events.map { it.seq })
        assertEquals(listOf("text.delta", "run.completed"), events.map { it.type })
        assertEquals("Hello", events.first().payload.getValue("text").jsonPrimitive.content)
        assertEquals("/v1/runs/run-1/events", recordedRequest().path)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun reconnectUsesLastReceivedSequenceInHeaderAndQuery() = runBlocking {
        server.enqueue(eventStream("id: 42\nevent: text.delta\ndata: {}\n\n"))
        server.enqueue(eventStream("id: 43\ndata: {\"event\":\"run.completed\"}\n\n"))

        val events = withTimeout(10_000) { client.events("run-1", lastSeq = 41).toList() }

        assertEquals(listOf(42L, 43L), events.map { it.seq })
        assertEquals("run.completed", events.last().type)
        val initial = recordedRequest()
        assertEquals("41", initial.getHeader("Last-Event-ID"))
        assertEquals("/v1/runs/run-1/events?last_seq=41", initial.path)
        val reconnect = recordedRequest()
        assertEquals("42", reconnect.getHeader("Last-Event-ID"))
        assertEquals("/v1/runs/run-1/events?last_seq=42", reconnect.path)
        assertEquals("Bearer test-token", reconnect.getHeader("Authorization"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun pollParsesSnakeCaseAndCamelCaseFields() = runBlocking {
        server.enqueue(MockResponse().setBody(
            """{"state":"failed","error_code":"timeout","last_step":2,"elapsed_ms":3000000000}""",
        ))
        server.enqueue(MockResponse().setBody(
            """{"state":"running","errorCode":"retrying","lastStep":3,"elapsedMs":4000000000}""",
        ))

        assertEquals(RunStatus("failed", "timeout", 2, 3_000_000_000), client.poll("run-1").getOrThrow())
        assertEquals(RunStatus("running", "retrying", 3, 4_000_000_000), client.poll("run-1").getOrThrow())
        val request = recordedRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/runs/run-1", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
    }

    private fun recordedRequest(): RecordedRequest =
        checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))

    private fun eventStream(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
}
