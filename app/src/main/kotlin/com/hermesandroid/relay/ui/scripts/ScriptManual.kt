package com.hermesandroid.relay.ui.scripts

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
data class ScriptManual(
    val scriptId: String = "",
    val version: String = "",
    val generatedAt: String = "",
    val title: String = "",
    val game: String = "",
    val updatedAt: String = "",
    val summary: String = "",
    val stepCount: Int = 0,
    val steps: List<ManualNode> = emptyList(),
    val pages: Map<String, PageDoc> = emptyMap(),
)

@Serializable
data class ManualNode(
    val kind: String = "",
    val title: String = "",
    val lines: List<String> = emptyList(),
    val images: List<ManualImage> = emptyList(),
    val children: List<ManualNode> = emptyList(),
    val then: List<ManualNode> = emptyList(),
    @SerialName("else") val otherwise: List<ManualNode> = emptyList(),
    val thenLabel: String? = null,
    val elseLabel: String? = null,
)

@Serializable
data class ManualImage(
    val asset: String = "",
    val caption: String = "",
    val w: Int = 0,
    val h: Int = 0,
)

@Serializable
data class PageDoc(
    val title: String = "",
    val need: Int = 0,
    val lines: List<String> = emptyList(),
    val checks: List<ManualCheck> = emptyList(),
    val schematic: String? = null,
)

@Serializable
data class ManualCheck(val line: String = "", val asset: String? = null)

@Serializable
private data class ManualMeta(val scriptId: String = "", val version: String, val generatedAt: String = "")

data class ManualLoadResult(
    val manual: ScriptManual? = null,
    val stale: Boolean = false,
    val error: String? = null,
)

private fun ScriptManual.assets(): Set<String> = buildSet {
    fun visit(node: ManualNode) {
        node.images.forEach { add(it.asset) }
        node.children.forEach(::visit)
        node.then.forEach(::visit)
        node.otherwise.forEach(::visit)
    }
    steps.forEach(::visit)
    pages.values.forEach { page ->
        page.schematic?.let { add(it) }
        page.checks.forEach { check -> check.asset?.let { add(it) } }
    }
}

private val scriptPattern = Regex("[A-Za-z0-9_-]{1,64}")
private val assetPattern = Regex("[0-9a-f]{16}[.]png")

class ScriptManualRepository(
    private val cacheRoot: File,
    private val fetchMeta: suspend (String) -> String,
    private val fetchDoc: suspend (String) -> String,
    private val fetchAsset: suspend (String) -> ByteArray,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun assetFile(scriptId: String, asset: String): File {
        require(scriptPattern.matches(scriptId) && assetPattern.matches(asset))
        return File(cacheRoot, "$scriptId/assets/$asset")
    }

    private fun decode(raw: String, id: String): ScriptManual =
        json.decodeFromString<ScriptManual>(raw).also { doc ->
            require(doc.scriptId.isEmpty() || doc.scriptId == id)
            doc.assets().forEach { assetFile(id, it) }
        }

    suspend fun load(scriptId: String): ManualLoadResult = withContext(Dispatchers.IO) {
        if (!scriptPattern.matches(scriptId)) return@withContext ManualLoadResult(error = "bad_script_id")
        val file = File(cacheRoot, "$scriptId/manual.json")
        val local = runCatching { decode(file.readText(), scriptId) }.getOrNull()
        try {
            val meta = json.decodeFromString<ManualMeta>(fetchMeta(scriptId))
            require(meta.scriptId.isEmpty() || meta.scriptId == scriptId)
            if (local != null && local.version == meta.version) {
                return@withContext ManualLoadResult(local)
            }
            val raw = fetchDoc(scriptId)
            val doc = decode(raw, scriptId)
            for (name in doc.assets()) {
                val target = assetFile(scriptId, name)
                if (!target.isFile) target.replaceAtomically(fetchAsset(name))
            }
            file.replaceAtomically(raw.toByteArray())
            ManualLoadResult(doc)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (local != null) ManualLoadResult(local, stale = true)
            else ManualLoadResult(error = failure.message?.take(160).orEmpty().ifBlank { failure.javaClass.simpleName })
        }
    }

    private fun File.replaceAtomically(bytes: ByteArray) {
        val dir = requireNotNull(parentFile)
        dir.mkdirs()
        val temp = File.createTempFile(name, ".tmp", dir)
        try {
            temp.writeBytes(bytes)
            Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            temp.delete()
        }
    }
}

private val manualClient = OkHttpClient()
private val metaClient = manualClient.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()

internal fun manualRepository(
    root: File,
    scriptId: String,
    baseUrl: () -> String,
    bearer: suspend () -> String?,
): ScriptManualRepository {
    suspend fun get(path: String, client: OkHttpClient = manualClient): ByteArray {
        val base = baseUrl().trim().trimEnd('/').ifBlank { throw IOException("API unavailable") }
        val request = Request.Builder().url("$base/scripts/manual/$path")
        bearer()?.trim()?.takeIf { it.isNotEmpty() }?.let { request.header("Authorization", "Bearer $it") }
        return client.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body.bytes()
        }
    }
    return ScriptManualRepository(
        root,
        fetchMeta = { get("$it/meta", metaClient).decodeToString() },
        fetchDoc = { get(it).decodeToString() },
        fetchAsset = { get("$scriptId/assets/$it") },
    )
}
