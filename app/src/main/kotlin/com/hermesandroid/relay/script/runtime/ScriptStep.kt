package com.hermesandroid.relay.script.runtime

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

@Serializable(with = ScriptStepSerializer::class)
sealed interface ScriptStep {
    val id: String?
    val timeoutMs: Long?
    val retries: Int

    data class Pause(val reason: String = "need_help", val pauseTimeoutMs: Long = 600_000,
        override val id: String? = null, override val timeoutMs: Long? = null,
        override val retries: Int = 0) : ScriptStep
    data class AskServer(val reason: String = "need_help", val pauseTimeoutMs: Long = 600_000,
        val thenSteps: List<ScriptStep> = emptyList(), override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0) : ScriptStep
    data class Tap(val x: Int, val y: Int, override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0) : ScriptStep
    data class LongPress(val x: Int, val y: Int, val durationMs: Long = 800,
        override val id: String? = null, override val timeoutMs: Long? = null,
        override val retries: Int = 0) : ScriptStep
    data class TapTemplate(
        val template: String,
        val area: List<Int>? = null,
        val min: Double = 0.90,
        val optional: Boolean = false,
        val asName: String? = null,
        val offsetX: Int = 0,
        val offsetY: Int = 0,
        val tap: Boolean = true,
        override val id: String? = null,
        override val timeoutMs: Long? = null,
        override val retries: Int = 0,
        val game: String? = null,
        /** false = 用最近一帧缓存（≤500ms 或画面未变）而不是强制重新取帧；同一静止画面上连做多次模板比对时省取帧时间。默认 true = 旧行为。 */
        val fresh: Boolean = true,
    ) : ScriptStep
    data class TapText(val text: String, override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0) : ScriptStep
    data class Wait(val ms: Long, override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0) : ScriptStep
    data class Probe(val expect: String, override val timeoutMs: Long? = null,
        override val id: String? = null, override val retries: Int = 0,
        val game: String? = null, val only: List<String> = emptyList()) : ScriptStep
    data class Read(val field: String, override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0,
        val asName: String = field, val optional: Boolean = false) : ScriptStep
    data class Swipe(val fromX: Int, val fromY: Int, val toX: Int, val toY: Int,
        val durationMs: Long = 400, override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0) : ScriptStep
    data class TapIfText(val text: String, val optional: Boolean = true,
        override val id: String? = null, override val timeoutMs: Long? = null,
        override val retries: Int = 0) : ScriptStep
    data class IfPage(val expect: String, val thenSteps: List<ScriptStep> = emptyList(),
        val elseSteps: List<ScriptStep> = emptyList(), override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0,
        val game: String? = null) : ScriptStep
    data class Loop(val times: Int, val maxTotalMs: Long = 600_000,
        val until: String? = null, val steps: List<ScriptStep> = emptyList(),
        override val id: String? = null, override val timeoutMs: Long? = null,
        override val retries: Int = 0, val timesFrom: String? = null,
        val untilCondition: UntilCondition? = null) : ScriptStep
    sealed interface UntilCondition
    /** Object-form until; keeping it separate preserves the legacy String property and JSON shape. */
    data class LoopUntil(val page: String, val spec: String? = null) : UntilCondition
    data class VarUntil(val name: String, val equals: String) : UntilCondition
    /** wait_ms defaults to 0 and is clamped to 0..90_000 ms. */
    data class Launch(val packageName: String? = null, val waitMs: Long = 0,
        override val id: String? = null, override val timeoutMs: Long? = null,
        override val retries: Int = 0) : ScriptStep
    /** Window identity is authoritative; optional orientation checks captured frame dimensions only. */
    data class WaitForeground(val packageName: String? = null, val orientation: String? = null,
        override val timeoutMs: Long? = 60_000, override val id: String? = null,
        override val retries: Int = 0) : ScriptStep {
        init { require(orientation == null || orientation in setOf("landscape", "portrait", "any")) { "invalid wait_foreground orientation" } }
    }
    data class ForceStop(val packageName: String, val waitMs: Long = 1_500,
        override val id: String? = null, override val timeoutMs: Long? = null,
        override val retries: Int = 0) : ScriptStep
    /** 立刻判一次当前页（不等待），结果写进变量。纯读，不点屏。 */
    data class Page(val asName: String = "page", override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0,
        val game: String? = null, val only: List<String> = emptyList()) : ScriptStep
    /** 按变量分支：equals / not_equals 二选一（都没给就是 equals 空串，恒不命中）。 */
    data class IfVar(val name: String, val equals: String? = null, val notEquals: String? = null,
        val thenSteps: List<ScriptStep> = emptyList(), val elseSteps: List<ScriptStep> = emptyList(),
        override val id: String? = null, override val timeoutMs: Long? = null,
        override val retries: Int = 0) : ScriptStep
    data class Include(val script: String, override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0) : ScriptStep
    data class SetVar(val name: String, val value: String, override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0) : ScriptStep
    data class IncrVar(val name: String, val by: Long = 1, override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0) : ScriptStep
    data class Log(val message: String, override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0) : ScriptStep
    data class Back(override val id: String? = null, override val timeoutMs: Long? = null,
        override val retries: Int = 0) : ScriptStep
    data class WaitStable(val stableFrames: Int = 3, val intervalMs: Long = 250,
        val stableTimeoutMs: Long = 10_000, val tolerance: Int = 2,
        override val id: String? = null, override val timeoutMs: Long? = null,
        override val retries: Int = 0) : ScriptStep
    data class Snapshot(val tag: String = "manual", override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0) : ScriptStep
    data class Pick(
        val cards: List<List<List<Int>>>,
        val mode: String = "min",
        val tapX: Int? = null,
        val tapDy: Int = 0,
        val fallbackIndex: Int = 0,
        val minConf: Double = 0.5,
        val dry: Boolean = false,
        val scale: Int = 1,
        override val id: String? = null,
        override val timeoutMs: Long? = null,
        override val retries: Int = 0,
    ) : ScriptStep {
        init {
            require(cards.isNotEmpty() && cards.all { card ->
                card.isNotEmpty() && card.all { area ->
                    area.size == 4 && area[0] >= 0 && area[1] >= 0 && area[2] > 0 && area[3] > 0 &&
                        area[0].toLong() + area[2] <= Int.MAX_VALUE &&
                        area[1].toLong() + area[3] <= Int.MAX_VALUE
                }
            }) { "invalid_script: pick cards must contain nonempty groups of [x,y,w,h] regions" }
            require(mode in setOf("min", "max")) { "invalid_script: pick mode must be min or max" }
            require(minConf.isFinite() && minConf in 0.0..1.0) { "invalid_script: pick min_conf must be 0..1" }
            require(scale in 1..6) { "invalid_script: pick scale must be 1..6" }
        }
    }
    data class TapWeakest(val fallbackIndex: Int = 0, val minConfidence: Double = 0.5,
        val dry: Boolean = false, override val id: String? = null,
        override val timeoutMs: Long? = null, override val retries: Int = 0,
        val centers: List<Int>, val y: Int) : ScriptStep
    /**
     * 冷启动到指定页的全自动流程，不依赖服务器逐步指挥：
     * 按窗口包名确认前台，连续两次命中目标包才开始判页；
     * 之后每 intervalMs 判一次页，命中 bootPage 就点 tapX/tapY（默认当前抓帧中心，无帧时退回屏幕尺寸），
     * 不传 x/y = 当前帧中心；显式传 x/y = 钉死坐标（单轴缺省时仅该轴取中心）。
     * 点完 2 秒复查，最多点 3 次；先处理 popup，再接受 homePage 或 accept 中的页面。
     * orientation 仅控制无帧时的默认中心方向，不参与前台判定。
     */
    data class ColdStart(val packageName: String? = null, val bootPage: String = "boot",
        val homePage: String = "home", val tapX: Int? = null, val tapY: Int? = null,
        val bootWaitMs: Long = 60_000, val homeWaitMs: Long = 90_000,
        val intervalMs: Long = 1_000,
        /** 主页上盖着的中心弹窗（判据里的 popup 页）；命中就点 popupX/popupY 关掉再继续等主页。 */
        val popupPage: String = "popup", val popupX: Int = 1580, val popupY: Int = 375,
        val maxPopups: Int = 3,
        val accept: List<String> = emptyList(), val orientation: String = "landscape",
        override val id: String? = null, override val timeoutMs: Long? = null,
        override val retries: Int = 0) : ScriptStep {
        init { require(orientation in setOf("landscape", "portrait", "any")) { "invalid coldStart orientation" } }
    }
}

object ScriptStepSerializer : KSerializer<ScriptStep> {
    // 与 LocalVisionBridgeRoutes 的 onlyPageKey 完全一致（含 {0,64}，空串也算合法）。
    private val ONLY_ENTRY_KEY = Regex("[A-Za-z0-9_-]{0,64}")

    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun deserialize(decoder: Decoder): ScriptStep {
        val json = (decoder as? JsonDecoder)?.decodeJsonElement() as? JsonObject
            ?: error("ScriptStep only supports JSON objects")
        fun text(name: String) = (json[name] as? JsonPrimitive)?.content
        fun required(name: String) = text(name) ?: error("missing '$name'")
        fun game(): String? = json["game"]?.takeUnless { it == kotlinx.serialization.json.JsonNull }?.let {
            require(it is JsonPrimitive && it.isString) { "game must be a string" }
            it.content
        }
        // page.only / probe.only 共用：与 LocalVisionBridgeRoutes 的校验保持一致，
        // 否则非法值能过解析、到路由才 400，而 runtime 只看 payload.page（400 时是 other），
        // expect="other" 会被当成命中。所以脚本侧先拒掉。
        fun onlyEntries(): List<String> {
            // 没这个键才是「不写」；"only":null 跟原来一样算非法
            if (!json.containsKey("only")) return emptyList()
            val value = json["only"] as? JsonArray ?: error("'only' must be an array of strings")
            require(value.size <= 32) { "'only' supports at most 32 entries" }
            return value.map { item ->
                require(item is JsonPrimitive && item.isString) { "'only' must be an array of strings" }
                require(ONLY_ENTRY_KEY.matches(item.content)) {
                    "'only' entries must match [A-Za-z0-9_-] and be at most 64 chars"
                }
                item.content
            }
        }
        val id = text("id")
        val timeout = (json["timeout_ms"] as? JsonPrimitive)?.longOrNull
        val retries = ((json["retries"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0)
        fun steps(name: String): List<ScriptStep> = (json[name] as? JsonArray)?.map {
            kotlinx.serialization.json.Json.decodeFromJsonElement(this, it)
        } ?: emptyList()
        return when (val op = required("op")) {
            "pause" -> ScriptStep.Pause(text("reason") ?: "need_help", (timeout ?: 600_000).coerceIn(0, 3_600_000), id, retries = retries)
            "ask_server" -> ScriptStep.AskServer(text("reason") ?: "need_help", (timeout ?: 600_000).coerceIn(0, 3_600_000), steps("then"), id, retries = retries)
            "tap" -> ScriptStep.Tap(required("x").toInt(), required("y").toInt(), id, timeout, retries)
            "long_press" -> {
                val duration = if ("duration_ms" in json) required("duration_ms").toLong() else 800L
                require(duration in 300L..5_000L) { "invalid_script: long_press duration_ms must be 300..5000" }
                ScriptStep.LongPress(required("x").toInt(), required("y").toInt(), duration, id, timeout, retries)
            }
            "tap_template" -> {
                val template = json["template"] ?: error("missing 'template'")
                require(template is JsonPrimitive && template.isString && template.content.isNotBlank() &&
                    '/' !in template.content && '\\' !in template.content &&
                    template.content != "." && template.content != "..") { "invalid 'template' filename" }
                val area = json["area"]?.let {
                    require(it is JsonArray && it.size == 4) { "'area' must contain four integers" }
                    it.map { coordinate ->
                        (coordinate as? JsonPrimitive)?.intOrNull ?: error("'area' must contain four integers")
                    }
                }
                val min = json["min"]?.let {
                    (it as? JsonPrimitive)?.content?.toDoubleOrNull()?.takeIf { score -> score.isFinite() }
                        ?: error("invalid 'min'")
                } ?: 0.90
                ScriptStep.TapTemplate(
                    template = template.content,
                    area = area,
                    min = min.coerceIn(0.50, 1.00),
                    optional = (json["optional"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    asName = text("as"),
                    offsetX = text("offset_x")?.toInt() ?: 0,
                    offsetY = text("offset_y")?.toInt() ?: 0,
                    tap = (json["tap"] as? JsonPrimitive)?.booleanOrNull ?: true,
                    game = game(),
                    fresh = (json["fresh"] as? JsonPrimitive)?.booleanOrNull ?: true,
                    id = id,
                    timeoutMs = timeout,
                    retries = retries,
                )
            }
            "tapText" -> ScriptStep.TapText(required("text"), id, timeout, retries)
            "wait" -> ScriptStep.Wait(required("ms").toLong(), id, timeout, retries)
            "probe" -> ScriptStep.Probe(required("expect"), timeout, id, retries, game(), onlyEntries())
            "read" -> ScriptStep.Read(required("field"), id, timeout, retries, text("as") ?: required("field"),
                (json["optional"] as? JsonPrimitive)?.booleanOrNull ?: false)
            "swipe" -> ScriptStep.Swipe(required("from_x").toInt(), required("from_y").toInt(),
                required("to_x").toInt(), required("to_y").toInt(),
                text("duration_ms")?.toLong() ?: 400, id, timeout, retries)
            "tapIfText" -> ScriptStep.TapIfText(required("text"),
                (json["optional"] as? JsonPrimitive)?.booleanOrNull ?: true, id, timeout, retries)
            "if_page" -> ScriptStep.IfPage(required("expect"), steps("then"), steps("else"), id, timeout, retries, game())
            "loop" -> {
                val until = json["until"]?.takeUnless { it == JsonNull }
                val condition = when (until) {
                    null -> null
                    is JsonPrimitive -> {
                        require(until.isString) { "until must be a string or condition object" }
                        null
                    }
                    is JsonObject -> {
                        when {
                            "page" in until -> {
                                val page = until["page"] as? JsonPrimitive
                                require(page != null && page.isString) { "until.page must be a string" }
                                val spec = until["spec"]?.takeUnless { it == JsonNull }
                                require(spec == null || spec is JsonPrimitive && spec.isString) { "until.spec must be a string" }
                                ScriptStep.LoopUntil(page.content, (spec as? JsonPrimitive)?.content)
                            }
                            "var" in until -> {
                                val name = until["var"] as? JsonPrimitive
                                val equals = until["equals"] as? JsonPrimitive
                                require(name != null && name.isString) { "until.var must be a string" }
                                require(equals != null && equals.isString) { "until.equals must be a string" }
                                ScriptStep.VarUntil(name.content, equals.content)
                            }
                            else -> error("until object must contain 'page' or 'var'")
                        }
                    }
                    else -> error("until must be a string or condition object")
                }
                ScriptStep.Loop(required("times").toInt(),
                    text("max_total_ms")?.toLong() ?: 600_000, (until as? JsonPrimitive)?.content,
                    steps("steps"), id, timeout, retries, text("times_from"), condition)
            }
            "force_stop" -> ScriptStep.ForceStop(required("package"), text("wait_ms")?.toLong() ?: 1_500, id, timeout, retries)
            "launch" -> ScriptStep.Launch(text("package"), text("wait_ms")?.toLong() ?: 0, id, timeout, retries)
            "wait_foreground" -> ScriptStep.WaitForeground(text("package"), text("orientation"), timeout ?: 60_000, id, retries)
            "page" -> ScriptStep.Page(text("as") ?: "page", id, timeout, retries, game(), onlyEntries())
            "if_var" -> ScriptStep.IfVar(required("name"), text("equals"), text("not_equals"),
                steps("then"), steps("else"), id, timeout, retries)
            "include" -> ScriptStep.Include(required("script"), id, timeout, retries)
            "set_var" -> ScriptStep.SetVar(required("name"), required("value"), id, timeout, retries)
            "incr_var" -> ScriptStep.IncrVar(required("name"), text("by")?.toLong() ?: 1, id, timeout, retries)
            "log" -> ScriptStep.Log(required("message"), id, timeout, retries)
            "back" -> ScriptStep.Back(id, timeout, retries)
            "wait_stable" -> ScriptStep.WaitStable(text("frames")?.toInt() ?: 3,
                text("interval_ms")?.toLong() ?: 250, text("timeout_ms")?.toLong() ?: 10_000,
                text("tolerance")?.toInt() ?: 2, id, null, retries)
            "snapshot" -> ScriptStep.Snapshot(text("tag") ?: "manual", id, timeout, retries)
            "pick" -> {
                fun integer(value: kotlinx.serialization.json.JsonElement?, field: String): Int =
                    (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                        ?: error("invalid_script: pick $field must be an integer")
                fun optionalInteger(field: String, default: Int): Int =
                    if (field in json) integer(json[field], field) else default
                val cards = json["cards"]
                require(cards is JsonArray) { "invalid_script: pick cards must be an array" }
                val regions = cards.map { card ->
                    require(card is JsonArray) { "invalid_script: pick card must be an array" }
                    card.map { area ->
                        require(area is JsonArray) { "invalid_script: pick region must be [x,y,w,h]" }
                        area.map { integer(it, "region coordinate") }
                    }
                }
                val mode = if ("mode" in json) {
                    val value = json["mode"]
                    require(value is JsonPrimitive && value.isString) { "invalid_script: pick mode must be a string" }
                    value.content
                } else "min"
                val minConf = if ("min_conf" in json) {
                    (json["min_conf"] as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()
                        ?: error("invalid_script: pick min_conf must be a number")
                } else 0.5
                val dry = if ("dry" in json) {
                    (json["dry"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                        ?: error("invalid_script: pick dry must be a boolean")
                } else false
                ScriptStep.Pick(regions, mode,
                    if ("tap_x" in json) integer(json["tap_x"], "tap_x") else null,
                    optionalInteger("tap_dy", 0), optionalInteger("fallback_index", 0), minConf, dry,
                    optionalInteger("scale", 1), id, timeout, retries)
            }
            "tapWeakest" -> ScriptStep.TapWeakest(text("fallback_index")?.toInt() ?: 0,
                text("min_confidence")?.toDouble() ?: 0.5,
                (json["dry"] as? JsonPrimitive)?.booleanOrNull ?: false, id, timeout, retries,
                centers = json["centers"]?.let { centers ->
                    require(centers is JsonArray && centers.size in 1..8) { "centers must contain 1..8 integers" }
                    centers.map {
                        (it as? JsonPrimitive)?.takeUnless { coordinate -> coordinate.isString }?.intOrNull
                            ?: error("centers must contain integers")
                    }
                } ?: error("invalid_script: missing 'centers'"),
                y = json["y"]?.let {
                    (it as? JsonPrimitive)?.takeUnless { coordinate -> coordinate.isString }?.intOrNull
                        ?: error("y must be an integer")
                } ?: error("invalid_script: missing 'y'"))
            "coldStart" -> ScriptStep.ColdStart(
                text("package"), text("boot") ?: "boot", text("home") ?: "home",
                (json["x"] as? JsonPrimitive)?.intOrNull,
                (json["y"] as? JsonPrimitive)?.intOrNull,
                text("boot_wait_ms")?.toLongOrNull() ?: 60_000,
                text("home_wait_ms")?.toLongOrNull() ?: 90_000,
                text("interval_ms")?.toLongOrNull() ?: 1_000,
                text("popup") ?: "popup",
                text("popup_x")?.toIntOrNull() ?: 1580,
                text("popup_y")?.toIntOrNull() ?: 375,
                text("max_popups")?.toIntOrNull() ?: 3,
                json["accept"]?.let { pages ->
                    require(pages is JsonArray) { "coldStart accept must be a string array" }
                    pages.map {
                        require(it is JsonPrimitive && it.isString) { "coldStart accept must contain strings" }
                        it.content
                    }
                } ?: emptyList(),
                text("orientation") ?: "landscape", id, timeout, retries)
            else -> throw UnsupportedOperationException("unsupported script op: $op")
        }
    }

    override fun serialize(encoder: Encoder, value: ScriptStep) {
        val fields = linkedMapOf<String, kotlinx.serialization.json.JsonElement>()
        fun put(name: String, value: String) { fields[name] = JsonPrimitive(value) }
        fun put(name: String, value: Number) { fields[name] = JsonPrimitive(value) }
        fun put(name: String, value: Boolean) { fields[name] = JsonPrimitive(value) }
        fun putSteps(name: String, value: List<ScriptStep>) {
            fields[name] = JsonArray(value.map { kotlinx.serialization.json.Json.encodeToJsonElement(this, it) })
        }
        when (value) {
            is ScriptStep.Pause -> { put("op", "pause"); put("reason", value.reason); put("timeout_ms", value.pauseTimeoutMs.coerceIn(0, 3_600_000)) }
            is ScriptStep.AskServer -> { put("op", "ask_server"); put("reason", value.reason)
                put("timeout_ms", value.pauseTimeoutMs.coerceIn(0, 3_600_000)); putSteps("then", value.thenSteps) }
            is ScriptStep.Tap -> { put("op", "tap"); put("x", value.x); put("y", value.y) }
            is ScriptStep.LongPress -> {
                require(value.durationMs in 300L..5_000L) { "invalid_script: long_press duration_ms must be 300..5000" }
                put("op", "long_press"); put("x", value.x); put("y", value.y); put("duration_ms", value.durationMs)
            }
            is ScriptStep.TapTemplate -> {
                put("op", "tap_template")
                put("template", value.template)
                value.area?.let { fields["area"] = JsonArray(it.map(::JsonPrimitive)) }
                put("min", value.min)
                put("optional", value.optional)
                value.asName?.let { put("as", it) }
                put("offset_x", value.offsetX)
                put("offset_y", value.offsetY)
                if (!value.tap) put("tap", false)
                value.game?.let { put("game", it) }
                if (!value.fresh) put("fresh", false)
            }
            is ScriptStep.TapText -> { put("op", "tapText"); put("text", value.text) }
            is ScriptStep.Wait -> { put("op", "wait"); put("ms", value.ms) }
            is ScriptStep.Probe -> { put("op", "probe"); put("expect", value.expect)
                value.game?.let { put("game", it) }
                if (value.only.isNotEmpty()) fields["only"] = JsonArray(value.only.map(::JsonPrimitive)) }
            is ScriptStep.Read -> { put("op", "read"); put("field", value.field)
                if (value.asName != value.field) put("as", value.asName)
                if (value.optional) put("optional", true) }
            is ScriptStep.Swipe -> { put("op", "swipe"); put("from_x", value.fromX); put("from_y", value.fromY)
                put("to_x", value.toX); put("to_y", value.toY); put("duration_ms", value.durationMs) }
            is ScriptStep.TapIfText -> { put("op", "tapIfText"); put("text", value.text); put("optional", value.optional) }
            is ScriptStep.IfPage -> { put("op", "if_page"); put("expect", value.expect)
                value.game?.let { put("game", it) }
                putSteps("then", value.thenSteps); putSteps("else", value.elseSteps) }
            is ScriptStep.Loop -> { put("op", "loop"); put("times", value.times)
                put("max_total_ms", value.maxTotalMs); value.timesFrom?.let { put("times_from", it) }
                when (val until = value.untilCondition) {
                    is ScriptStep.LoopUntil -> {
                        val condition = linkedMapOf<String, kotlinx.serialization.json.JsonElement>(
                            "page" to JsonPrimitive(until.page))
                        until.spec?.let { condition["spec"] = JsonPrimitive(it) }
                        fields["until"] = JsonObject(condition)
                    }
                    is ScriptStep.VarUntil -> fields["until"] = JsonObject(mapOf(
                        "var" to JsonPrimitive(until.name), "equals" to JsonPrimitive(until.equals)))
                    null -> value.until?.let { put("until", it) }
                }
                putSteps("steps", value.steps) }
            is ScriptStep.ForceStop -> { put("op", "force_stop"); put("package", value.packageName); put("wait_ms", value.waitMs) }
            is ScriptStep.Launch -> { put("op", "launch"); value.packageName?.let { put("package", it) }; put("wait_ms", value.waitMs) }
            is ScriptStep.WaitForeground -> { put("op", "wait_foreground")
                value.packageName?.let { put("package", it) }; value.orientation?.let { put("orientation", it) } }
            is ScriptStep.Page -> { put("op", "page"); put("as", value.asName)
                value.game?.let { put("game", it) }
                if (value.only.isNotEmpty()) fields["only"] = JsonArray(value.only.map(::JsonPrimitive)) }
            is ScriptStep.IfVar -> { put("op", "if_var"); put("name", value.name)
                value.equals?.let { put("equals", it) }
                value.notEquals?.let { put("not_equals", it) }
                putSteps("then", value.thenSteps); putSteps("else", value.elseSteps) }
            is ScriptStep.Include -> { put("op", "include"); put("script", value.script) }
            is ScriptStep.SetVar -> { put("op", "set_var"); put("name", value.name); put("value", value.value) }
            is ScriptStep.IncrVar -> { put("op", "incr_var"); put("name", value.name); put("by", value.by) }
            is ScriptStep.Log -> { put("op", "log"); put("message", value.message) }
            is ScriptStep.Back -> put("op", "back")
            is ScriptStep.WaitStable -> { put("op", "wait_stable"); put("frames", value.stableFrames)
                put("interval_ms", value.intervalMs); put("timeout_ms", value.stableTimeoutMs); put("tolerance", value.tolerance) }
            is ScriptStep.Snapshot -> { put("op", "snapshot"); put("tag", value.tag) }
            is ScriptStep.Pick -> {
                put("op", "pick")
                fields["cards"] = JsonArray(value.cards.map { card ->
                    JsonArray(card.map { area -> JsonArray(area.map(::JsonPrimitive)) })
                })
                put("mode", value.mode)
                value.tapX?.let { put("tap_x", it) }
                put("tap_dy", value.tapDy); put("fallback_index", value.fallbackIndex)
                put("min_conf", value.minConf); put("dry", value.dry)
                if (value.scale != 1) put("scale", value.scale)
            }
            is ScriptStep.TapWeakest -> { put("op", "tapWeakest"); put("fallback_index", value.fallbackIndex)
                put("min_confidence", value.minConfidence); put("dry", value.dry)
                fields["centers"] = JsonArray(value.centers.map(::JsonPrimitive)); put("y", value.y) }
            is ScriptStep.ColdStart -> { put("op", "coldStart")
                value.packageName?.let { put("package", it) }
                put("boot", value.bootPage); put("home", value.homePage)
                value.tapX?.let { put("x", it) }; value.tapY?.let { put("y", it) }
                put("boot_wait_ms", value.bootWaitMs); put("home_wait_ms", value.homeWaitMs)
                put("interval_ms", value.intervalMs)
                put("popup", value.popupPage); put("popup_x", value.popupX); put("popup_y", value.popupY)
                put("max_popups", value.maxPopups)
                fields["accept"] = JsonArray(value.accept.map(::JsonPrimitive))
                put("orientation", value.orientation) }
        }
        value.id?.let { put("id", it) }
        if (value !is ScriptStep.Pause && value !is ScriptStep.AskServer) value.timeoutMs?.let { put("timeout_ms", it) }
        if (value.retries != 0) put("retries", value.retries)
        (encoder as? JsonEncoder)?.encodeJsonElement(JsonObject(fields))
            ?: error("ScriptStep only supports JSON")
    }
}

@Serializable
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
data class RuntimeScript(
    val id: String,
    val targetPackages: List<String>,
    val steps: List<ScriptStep>,
    val vars: Map<String, JsonPrimitive> = emptyMap(),
    @SerialName("on_fail") val onFail: List<ScriptStep> = emptyList(),
    @SerialName("hold_foreground_ms") val holdForegroundMs: Long = 0L,
    val game: String? = null,
    @SerialName("package") val packageName: String? = null,
    val orientation: String? = null,
    @SerialName("boot") val bootPage: String? = null,
    @SerialName("home") val homePage: String? = null,
    @SerialName("auto_evidence") val autoEvidence: Boolean = true,
    @SerialName("start_at") @kotlinx.serialization.json.JsonNames("startAt") val startAt: Int = 0,
)

internal fun RuntimeScript.hasValidStartAt(): Boolean =
    startAt in steps.indices || (startAt == 0 && steps.isEmpty())
