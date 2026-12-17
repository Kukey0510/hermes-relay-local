package com.hermesandroid.relay.network.upstream

import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.serializer

/**
 * Shapes returned by the relay-gateway `/panel/...` endpoints. Every window is nullable on purpose:
 * the gateway answers 200 with a `null` slice plus an `error` string when one provider's usage
 * script cannot be parsed, so a missing window must degrade to "unknown", not crash the decode.
 */
@Serializable
internal data class PanelQuota(
    val ocg: PanelOcgQuota = PanelOcgQuota(),
    val codex: PanelCodexQuota = PanelCodexQuota(),
)

@Serializable
internal data class PanelOcgQuota(
    val rolling: PanelQuotaWindow? = null,
    val weekly: PanelQuotaWindow? = null,
    val monthly: PanelQuotaWindow? = null,
)

@Serializable
internal data class PanelCodexQuota(
    @SerialName("five_hour") val fiveHours: PanelQuotaWindow? = null,
    val weekly: PanelQuotaWindow? = null,
) {
    /** The plan name rides on the weekly window in the gateway payload. */
    val plan: String? get() = weekly?.plan
}

@Serializable
internal data class PanelQuotaWindow(
    @SerialName("used_percent") val usedPercent: Double = 0.0,
    @SerialName("resets_at") val resetsAt: String? = null,
    @SerialName("next_reset") val nextReset: String? = null,
    val plan: String? = null,
) {
    val remainingPercent: Int get() = (100 - usedPercent).roundToInt()
}

@Serializable
internal data class PanelIdea(
    val id: JsonPrimitive,
    val title: String,
    val status: String,
    val artifacts: List<String> = emptyList(),
) {
    init {
        require(id !is JsonNull)
    }
}

internal fun groupPanelIdeasByStatus(ideas: List<PanelIdea>): Map<String, List<PanelIdea>> =
    ideas.groupBy { it.status }

@Serializable
internal data class PanelIdeaDetail(
    val id: String,
    val code: String,
    val title: String,
    val status: String,
    val description: String,
    val artifacts: List<PanelIdeaArtifact> = emptyList(),
)

@Serializable
internal data class PanelIdeaArtifact(val name: String, val content: String)

@Serializable
internal data class PanelTag(val name: String, val count: Int)

@Serializable
data class SessionTag(
    val name: String,
    val note: String? = null,
    val sessions: List<TagSession>,
)

@Serializable
data class TagSession(
    @SerialName("session_id") val sessionId: String,
    val title: String? = null,
    val platform: String? = null,
)

internal inline fun <reified T> Json.decodePanelList(body: String, key: String): List<T> {
    val root = parseToJsonElement(body)
    val rows = if (root is JsonObject) requireNotNull(root[key]) else root
    return decodeFromJsonElement(ListSerializer(serializer<T>()), rows)
}
