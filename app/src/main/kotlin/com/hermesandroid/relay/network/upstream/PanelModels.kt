package com.hermesandroid.relay.network.upstream

import kotlin.math.roundToInt
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.serializer

@Serializable
internal data class PanelQuota(
    val ocg: PanelOcgQuota,
    val codex: PanelCodexQuota,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class PanelOcgQuota(
    @SerialName("5h")
    @JsonNames("five_hours", "five_hour")
    val fiveHours: PanelQuotaWindow,
    @JsonNames("week") val weekly: PanelQuotaWindow,
    @JsonNames("month") val monthly: PanelQuotaWindow,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class PanelCodexQuota(
    @SerialName("5h")
    @JsonNames("five_hours", "five_hour")
    val fiveHours: PanelQuotaWindow,
    @JsonNames("week") val weekly: PanelQuotaWindow,
    val plan: String,
)

@Serializable
internal data class PanelQuotaWindow(
    @SerialName("used_percent") val usedPercent: Double,
    @SerialName("reset_at") val resetAt: String,
) {
    val remainingPercent: Int get() = (100 - usedPercent).roundToInt()
}

@Serializable
internal data class PanelIdea(
    val id: JsonPrimitive,
    val title: String,
    val status: String,
) {
    init {
        require(id !is JsonNull)
    }
}

@Serializable
internal data class PanelTag(val name: String, val count: Int)

internal inline fun <reified T> Json.decodePanelList(body: String, key: String): List<T> {
    val root = parseToJsonElement(body)
    val rows = if (root is JsonObject) requireNotNull(root[key]) else root
    return decodeFromJsonElement(ListSerializer(serializer<T>()), rows)
}
