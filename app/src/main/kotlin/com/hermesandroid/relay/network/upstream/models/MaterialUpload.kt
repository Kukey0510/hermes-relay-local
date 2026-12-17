package com.hermesandroid.relay.network.upstream.models

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

@Serializable
internal data class MaterialUpload(
    val game: String,
    @SerialName("shot_id") val shotId: String,
    val meta: MaterialShotMeta,
    val ann: MaterialAnnotations,
    @SerialName("png_base64") val pngBase64: String,
)

@Serializable
internal data class MaterialShotMeta(
    val w: Int,
    val h: Int,
    val rotation: Int,
    @SerialName("package") val packageName: String,
    val device: String,
)

@Serializable
internal data class MaterialAnnotations(val version: Int, val items: List<MaterialAnnotation>)

@OptIn(ExperimentalSerializationApi::class)
@JsonClassDiscriminator("kind")
@Serializable
internal sealed interface MaterialAnnotation {
    @Serializable
    @SerialName("point")
    data class Point(val x: Int, val y: Int) : MaterialAnnotation

    @Serializable
    @SerialName("rect")
    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) : MaterialAnnotation
}
