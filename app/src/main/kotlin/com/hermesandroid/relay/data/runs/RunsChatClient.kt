package com.hermesandroid.relay.data.runs

import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources

data class RunEvent(val seq: Long?, val type: String, val payload: JsonObject)

data class RunStatus(val state: String, val errorCode: String?, val lastStep: Int?, val elapsedMs: Long?)

class RunsChatClient(
    private val baseUrl: String,
    private val tokenProvider: () -> String?,
    private val client: OkHttpClient = OkHttpClient(),
) {
    private val eventSources = EventSources.createFactory(client)

    suspend fun submit(sessionId: String, text: String, clientMsgId: String): Result<String> =
        execute(request = {
            val body = buildJsonObject {
                put("session_id", sessionId)
                put("message", text)
                put("input", text)
                put("client_msg_id", clientMsgId)
                put("metadata", buildJsonObject { put("client_msg_id", clientMsgId) })
            }
            request(runsUrl().build()).post(body.toString().toRequestBody(JSON)).build()
        }) { response ->
            val payload = response.jsonObject()
            sequenceOf("run_id", "runId", "id")
                .mapNotNull { payload.string(it) }
                .firstOrNull { it.isNotBlank() }
                ?: throw IOException("Runs response is missing a run ID")
        }

    fun events(runId: String, lastSeq: Long? = null): Flow<RunEvent> = flow {
        var cursor = lastSeq
        flow { emitAll(subscribe(runId, cursor)) }
            .retryWhen { cause, attempt ->
                if (cause is CancellationException || attempt >= RECONNECT_DELAYS.size) {
                    false
                } else {
                    delay(RECONNECT_DELAYS[attempt.toInt()])
                    true
                }
            }
            .collect { event ->
                emit(event)
                event.seq?.let { cursor = maxOf(cursor ?: it, it) }
            }
    }

    suspend fun poll(runId: String): Result<RunStatus> =
        execute(request = { request(runsUrl(runId).build()).build() }) { response ->
            val payload = response.jsonObject()
            RunStatus(
                state = payload.string("state") ?: payload.string("status")
                    ?: throw IOException("Runs response is missing state"),
                errorCode = payload.string("error_code") ?: payload.string("errorCode"),
                lastStep = payload.string("last_step")?.toIntOrNull()
                    ?: payload.string("lastStep")?.toIntOrNull(),
                elapsedMs = payload.string("elapsed_ms")?.toLongOrNull()
                    ?: payload.string("elapsedMs")?.toLongOrNull(),
            )
        }

    suspend fun steer(runId: String, text: String): Result<Unit> =
        postAction(runId, "steer", buildJsonObject { put("message", text) })

    suspend fun stop(runId: String): Result<Unit> =
        postAction(runId, "stop", buildJsonObject {})

    private fun subscribe(runId: String, cursor: Long?): Flow<RunEvent> = callbackFlow {
        val url = runsUrl(runId).addPathSegment("events")
        cursor?.let { url.addQueryParameter("last_seq", it.toString()) }
        val request = request(url.build()).apply {
            cursor?.let { header("Last-Event-ID", it.toString()) }
        }.build()
        val source = eventSources.newEventSource(request, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val payload = try {
                    Json.parseToJsonElement(data).jsonObject
                } catch (error: IllegalArgumentException) {
                    close(IOException("Invalid run event payload", error))
                    return
                }
                val event = RunEvent(id?.toLongOrNull(), type ?: payload.string("event") ?: "message", payload)
                val sent = trySend(event)
                if (sent.isFailure) {
                    // Resume from the last delivered sequence if the collector falls behind.
                    close(IOException("Run event buffer is full"))
                } else if (event.type in TERMINAL_EVENTS) {
                    close()
                }
            }

            override fun onClosed(eventSource: EventSource) {
                close(IOException("Run event stream closed before completion"))
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                close(
                    if (response != null && !response.isSuccessful) httpError(response)
                    else t ?: IOException("Run event stream failed"),
                )
            }
        })
        awaitClose { source.cancel() }
    }

    private suspend fun postAction(runId: String, action: String, body: JsonObject): Result<Unit> =
        execute(request = {
            request(runsUrl(runId).addPathSegment(action).build())
                .post(body.toString().toRequestBody(JSON))
                .build()
        }) { Unit }

    private fun runsUrl(runId: String? = null): HttpUrl.Builder =
        baseUrl.trimEnd('/').toHttpUrl().newBuilder().addPathSegments("v1/runs").apply {
            runId?.let { addPathSegment(it) }
        }

    private fun request(url: HttpUrl): Request.Builder = Request.Builder().url(url).apply {
        tokenProvider()?.let { header("Authorization", "Bearer $it") }
    }

    private suspend fun <T> execute(request: () -> Request, decode: (Response) -> T): Result<T> =
        try {
            suspendCancellableCoroutine { continuation ->
                val call = client.newCall(request())
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        continuation.resume(Result.failure(e))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = response.use {
                            runCatching {
                                if (!it.isSuccessful) throw httpError(it)
                                decode(it)
                            }
                        }
                        continuation.resume(result)
                    }
                })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }

    private fun httpError(response: Response): IOException = try {
        val excerpt = response.peekBody(2_000).string().take(500)
        IOException("HTTP ${response.code}: $excerpt")
    } catch (error: IOException) {
        IOException("HTTP ${response.code}: could not read response body", error)
    }

    private fun Response.jsonObject(): JsonObject =
        Json.parseToJsonElement(body.string()).jsonObject

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

    private companion object {
        val JSON = "application/json".toMediaType()
        val RECONNECT_DELAYS = longArrayOf(500, 1_000, 2_000)
        val TERMINAL_EVENTS = setOf("run.completed", "run.failed", "run.cancelled")
    }
}
