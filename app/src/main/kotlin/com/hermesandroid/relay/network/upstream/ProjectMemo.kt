package com.hermesandroid.relay.network.upstream

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class ProjectMemo(
    val id: String,
    val type: String,
    val title: String,
    val body: String,
    @SerialName("due_at") val dueAt: Long? = null,
    val done: Boolean,
    val pinned: Boolean,
    @SerialName("updated_at") val updatedAt: Long? = null,
)

@Serializable
internal data class ProjectMemosResponse(
    val ok: Boolean,
    val data: ProjectMemoItems? = null,
)

@Serializable
internal data class ProjectMemoItems(val items: List<ProjectMemo>)
