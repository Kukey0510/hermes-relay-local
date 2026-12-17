package com.hermesandroid.relay.accessibility

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.axiomlabs.hermesrelay.localvision.isValidLocalVisionGame
import com.hermesandroid.relay.HermesRelayApp
import com.hermesandroid.relay.R
import com.hermesandroid.relay.network.upstream.models.MaterialShotMeta
import com.hermesandroid.relay.script.runtime.ScriptRuntime
import com.hermesandroid.relay.ui.scripts.ScriptCatalog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.hypot
import kotlin.math.roundToInt

/** New window coordinate from one pointer frame; layout anchors are never added twice. */
internal fun recorderDragDelta(
    currentLayoutX: Float, previousPointerX: Float, currentPointerX: Float,
    min: Int, max: Int, activePointerId: Long = 0, pointerId: Long = activePointerId,
): Float {
    if (pointerId != activePointerId) return currentLayoutX
    return (currentLayoutX + currentPointerX - previousPointerX).coerceIn(min.toFloat(), max.toFloat())
}

internal fun recorderSnapX(position: Int, right: Int, screenWidth: Int): Int = when {
    position <= screenWidth * 0.1f -> 0
    right - position <= screenWidth * 0.1f -> right
    else -> position
}

/** Service-owned; constructing this object never mounts a window. All mutations run on main. */
class GestureRecorder(private val service: HermesAccessibilityService) {
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = service.getSharedPreferences("gesture_recorder", Context.MODE_PRIVATE)
    private val model = GestureRecording().apply {
        // A durable marker detects process death. Never restore partially recorded actions.
        if (prefs.getBoolean("unfinished", false)) discard(lost = true)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private val operations = Mutex()
    private var capture: CaptureView? = null
    private var captureParams: WindowManager.LayoutParams? = null
    private var controls: ComposeView? = null
    private var controlParams: WindowManager.LayoutParams? = null
    private var owner: RecorderWindowOwner? = null
    private var suspendedControls: Pair<ComposeView, WindowManager.LayoutParams>? = null
    private var materialCapture: Job? = null
    private var materialView: ComposeView? = null
    private var materialParams: WindowManager.LayoutParams? = null
    private var selectedGame: String? = null
    private var forwarding: Job? = null
    private var forwardingActive = false
    private var startedAt = 0L
    private var inputEpoch = 0L
    private var version by mutableStateOf(0)
    private var expanded by mutableStateOf(false)
    private var exitPanel by mutableStateOf(false)
    private var controlsDragging = false
    private var dragLayoutX = 0f
    private var dragLayoutY = 0f
    private var resumeAfterPrompt = false
    private val idleTimeout = Runnable {
        Log.w(TAG, "recorder inactive for 30 minutes; discarding session")
        close(lost = true)
    }

    val hasWindows: Boolean get() = capture != null || controls != null || suspendedControls != null

    /** Called only by an explicit app button. Idle controls let Start work over the game. */
    fun showControls(game: String? = null): JsonObject {
        gate()?.let { return error(it) }
        return try {
            selectedGame = game?.takeIf(::isValidLocalVisionGame)
            resetControlsSession()
            if (!forwardingActive && (model.state == GestureRecording.State.RECORDING || model.state == GestureRecording.State.PAUSED)) {
                mountCapture()
            }
            mountControls()
            activity()
            status()
        } catch (failure: Exception) {
            Log.w(TAG, "recorder controls unavailable", failure)
            close(lost = true)
            error("overlay_unavailable")
        }
    }

    suspend fun command(operation: String): JsonObject = withContext(Dispatchers.Main.immediate) {
        // A second stop waits for the first callback/save, then returns the same cached JSON.
        operations.withLock {
            gate()?.let { return@withLock error(it) }
            activity()
            when (operation) {
                "start" -> start()
                "pause" -> transition(model.pause())
                "resume" -> transition(model.resume())
                "stop" -> {
                    // A bridge stop is the caller's explicit save request. A local Stop still
                    // requires the user to choose Save; polling must not override that choice.
                    if (model.pendingSave) error("confirmation_required") else stop(save = true)
                }
                else -> error("unknown_recorder_command")
            }
        }
    }

    private fun gate(): String? = when {
        ScriptRuntime.isRunning() -> "script_running"
        !service.isMasterEnabled() -> "bridge_disabled"
        service.hasRecorderConfirmation -> "confirmation_pending"
        service.hasRecorderScreenReads -> "screen_busy"
        suspendedControls != null || materialCapture?.isActive == true -> "material_capture_active"
        else -> null
    }

    private fun start(): JsonObject {
        if (forwardingActive) return error("gesture_in_progress")
        val failure = model.start(UUID.randomUUID().toString())
        if (failure != null) return error(failure)
        // Synchronous persistence: a killed process must not look like a clean idle session.
        if (!prefs.edit().putBoolean("unfinished", true).commit()) {
            close(lost = true)
            return error("recorder_lost")
        }
        startedAt = SystemClock.uptimeMillis()
        inputEpoch++
        return try {
            mountCapture()
            mountControls()
            expanded = false
            refresh()
            status()
        } catch (failure: Exception) {
            Log.w(TAG, "recorder capture unavailable", failure)
            close(lost = true)
            error("overlay_unavailable")
        }
    }

    private fun transition(failure: String?): JsonObject {
        if (model.state == GestureRecording.State.LOST) return error("recorder_lost")
        if (failure != null) return error(failure)
        inputEpoch++ // A finger held across a pause/resume boundary is never recorded.
        refresh()
        return status()
    }

    private suspend fun stop(save: Boolean): JsonObject {
        model.stop()?.let { return error(it) }
        inputEpoch++
        expanded = true
        refresh()
        removeCapture()
        forwarding?.join() // Return only after the last captured action reached its callback.
        if (model.state == GestureRecording.State.LOST) return error("recorder_lost")
        refresh()
        return if (save) saveResult() else status()
    }

    private fun saveResult(): JsonObject {
        val result = model.save() ?: return error("not_recording")
        prefs.edit().putBoolean("unfinished", false).apply()
        refresh()
        // Result remains in memory for an idempotent POST /recorder/stop; never touch catalog.
        return result
    }

    /** The runtime reserves its run first, then awaits this before any action or frame capture. */
    suspend fun prepareForScript() {
        inputEpoch++
        if (model.state == GestureRecording.State.RECORDING || model.state == GestureRecording.State.PAUSED || model.pendingSave) {
            model.discard(lost = true)
        }
        removeWindows()
        forwarding?.join()
    }

    suspend fun suspendForConfirmation() {
        resumeAfterPrompt = model.state == GestureRecording.State.RECORDING
        if (resumeAfterPrompt) model.pause()
        inputEpoch++
        if (materialCapture?.isActive == true && materialView == null) restoreFromMaterial()
        // CI-UNVERIFIED: the existing SYSTEM_ALERT_WINDOW confirmation must receive real
        // touches, with neither its Allow/Deny buttons nor recorder controls captured/injected.
        windowTouchable(capture, captureParams, false, 0f)
        windowTouchable(controls, controlParams, false, 0f)
        materialParams?.let { it.flags = it.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE }
        windowTouchable(materialView, materialParams, false, 0f)
        materialView?.visibility = View.GONE
        forwarding?.join() // Finish any previously injected game stroke before showing Allow.
        refresh()
    }

    fun restoreAfterConfirmation() {
        if (ScriptRuntime.isRunning() || !service.isMasterEnabled()) return
        if (resumeAfterPrompt && model.state == GestureRecording.State.PAUSED) model.resume()
        resumeAfterPrompt = false
        inputEpoch++
        if (!forwardingActive) windowTouchable(capture, captureParams, true, 1f)
        windowTouchable(controls, controlParams, true, 0.9f)
        materialParams?.let { it.flags = it.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() }
        materialView?.visibility = View.VISIBLE
        windowTouchable(materialView, materialParams, true, 1f)
        refresh()
    }

    private fun windowTouchable(view: View?, layout: WindowManager.LayoutParams?, touchable: Boolean, alpha: Float) {
        if (view == null || layout == null) return
        layout.flags = if (touchable) layout.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        layout.alpha = alpha
        runCatching { wm.updateViewLayout(view, layout) }.onFailure {
            Log.w(TAG, "recorder window layout failed", it)
        }
    }

    /** Lifecycle callbacks are on main. Android removes the process-owned windows on process death. */
    fun close(lost: Boolean) {
        inputEpoch++
        val active = model.state == GestureRecording.State.RECORDING || model.state == GestureRecording.State.PAUSED
        if (lost || (!active && model.result() == null)) model.discard(lost)
        if (!lost && !active) prefs.edit().putBoolean("unfinished", false).apply()
        // Let an already injected stroke reach its callback. Script startup joins it before
        // taking control; cancelling only the coroutine would leave Android's stroke running.
        removeWindows()
        refresh()
    }

    fun destroy() {
        close(lost = true)
        scope.cancel()
    }

    private fun status(): JsonObject = buildJsonObject {
        put("ok", true); put("session_id", model.sessionId)
        put("state", model.state.name.lowercase()); put("step_count", model.stepCount)
        put("gesture_count", model.gestureCount)
    }

    private fun error(code: String): JsonObject = buildJsonObject {
        put("ok", false); put("error", code)
    }

    private fun refresh() { version++ }
    private fun activity() {
        handler.removeCallbacks(idleTimeout)
        handler.postDelayed(idleTimeout, 30L * 60 * 1_000)
    }

    private fun params(width: Int, height: Int) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.LEFT }

    private fun fullScreenParams() =
        params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT).apply {
            flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            // rawX/rawY and injected gestures share physical screen coordinates, including insets.
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }

    private fun mountCapture() {
        if (capture != null) return
        val view = CaptureView()
        val layout = fullScreenParams()
        if (service.hasRecorderConfirmation) {
            layout.flags = layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            layout.alpha = 0f
        }
        // CI-UNVERIFIED: verify full-display raw pixel coordinates and insets on the target phone.
        wm.addView(view, layout)
        capture = view
        captureParams = layout
        // A remounted full-screen capture must stay below the existing controls.
        controls?.let { control ->
            val controlLayout = checkNotNull(controlParams)
            wm.removeViewImmediate(control)
            wm.addView(control, controlLayout)
        }
    }

    private fun resetControlsSession() {
        if (model.resetForControls()) {
            expanded = false
            exitPanel = false
            resumeAfterPrompt = false
            prefs.edit().putBoolean("unfinished", false).apply()
            refresh()
        }
    }

    private fun mountControls() {
        if (controls != null) return
        resetControlsSession()
        val lifecycleOwner = RecorderWindowOwner()
        owner = lifecycleOwner
        lifecycleOwner.start()
        val view = ComposeView(service).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                @Suppress("UNUSED_VARIABLE") val observedVersion = version
                MaterialTheme {
                    Column(Modifier.widthIn(max = 240.dp).background(Color(0xDD222222), RoundedCornerShape(16.dp))) {
                        val recording = model.state == GestureRecording.State.RECORDING
                        val paused = model.state == GestureRecording.State.PAUSED
                        val primaryLabel = stringResource(when {
                            model.pendingSave -> R.string.recorder_stop
                            recording -> R.string.recorder_pause
                            paused -> R.string.recorder_resume
                            else -> R.string.recorder_start
                        })
                        Row(Modifier.height(44.dp).pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                prepareControlsDrag()
                                var totalX = 0f
                                var totalY = 0f
                                var dragging = false
                                var cancelled = false
                                var upTime = down.uptimeMillis
                                try {
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change == null) { cancelled = true; break }
                                        totalX += change.position.x - change.previousPosition.x
                                        totalY += change.position.y - change.previousPosition.y
                                        if (hypot(totalX.toDouble(), totalY.toDouble()) > 12.dp.toPx()) dragging = true
                                        if (dragging) {
                                            moveControls(change.previousPosition.x, change.previousPosition.y,
                                                change.position.x, change.position.y, down.id.value, change.id.value)
                                            change.consume()
                                        }
                                        upTime = change.uptimeMillis
                                        if (!change.pressed && !dragging && upTime - down.uptimeMillis > 300) {
                                            // Consume before child click handlers see this release.
                                            change.consume()
                                        }
                                    } while (change.pressed)
                                } finally {
                                    if (dragging) snapControls() else controlsDragging = false
                                }
                                activity()
                                if (!dragging && !cancelled && upTime - down.uptimeMillis > 300) {
                                    exitPanel = true
                                    expanded = true
                                }
                            }
                        }, verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                modifier = Modifier.size(44.dp),
                                onClick = {
                                    if (!model.pendingSave) local {
                                        when (model.state) {
                                            GestureRecording.State.RECORDING -> transition(model.pause())
                                            GestureRecording.State.PAUSED -> transition(model.resume())
                                            else -> start()
                                        }
                                    }
                                },
                            ) {
                                Icon(when {
                                    model.pendingSave -> Icons.Default.Stop
                                    recording -> Icons.Default.Pause
                                    else -> Icons.Default.PlayArrow
                                }, primaryLabel, tint = if (recording) Color.Red else Color.White,
                                    modifier = Modifier.size(22.dp))
                            }
                            Text(stringResource(R.string.recorder_gesture_count, model.gestureCount),
                                color = Color.White, fontSize = 12.sp, maxLines = 1,
                                modifier = Modifier.widthIn(max = 96.dp).padding(horizontal = 4.dp))
                            TextButton(onClick = ::takeMaterialShot) {
                                Text(stringResource(R.string.material_capture), color = Color.White)
                            }
                            IconButton(modifier = Modifier.size(44.dp), onClick = { activity(); expanded = !expanded }) {
                                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    stringResource(if (expanded) R.string.recorder_collapse else R.string.recorder_expand),
                                    tint = Color.White)
                            }
                        }
                        if (expanded) {
                            Row {
                                IconButton(modifier = Modifier.size(44.dp), enabled = recording || paused,
                                    onClick = { local { stop(save = false) } }) {
                                    Icon(Icons.Default.Stop, stringResource(R.string.recorder_stop))
                                }
                                IconButton(modifier = Modifier.size(44.dp), enabled = model.pendingSave,
                                    onClick = { local { saveResult() } }) {
                                    Icon(Icons.Default.Save, stringResource(R.string.recorder_save))
                                }
                                IconButton(modifier = Modifier.size(44.dp), enabled = model.pendingSave, onClick = {
                                    activity()
                                    model.discard()
                                    prefs.edit().putBoolean("unfinished", false).apply()
                                    refresh()
                                }) {
                                    Icon(Icons.Default.Delete, stringResource(R.string.recorder_discard))
                                }
                                IconButton(modifier = Modifier.size(44.dp), onClick = { activity(); exitPanel = !exitPanel }) {
                                    Icon(Icons.Default.Close, stringResource(R.string.recorder_exit), tint = Color.White)
                                }
                            }
                            if (exitPanel) {
                                Row(Modifier.width(144.dp).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.recorder_exit_confirm), color = Color.White,
                                        modifier = Modifier.weight(1f), fontSize = 12.sp)
                                    IconButton(onClick = { close(lost = false) }) {
                                        Icon(Icons.Default.ExitToApp, stringResource(R.string.recorder_exit), tint = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val bounds = screenBounds()
        val layout = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            x = prefs.getInt("x", bounds.width()).coerceIn(0, bounds.width())
            y = prefs.getInt("y", bounds.height() / 3).coerceIn(0, bounds.height())
            alpha = 0.9f
        }
        // CI-UNVERIFIED: verify controls stay above capture and their taps/drags never reach the game.
        wm.addView(view, layout)
        controls = view
        controlParams = layout
        view.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) clampControls()
        }
    }

    private fun local(block: suspend () -> JsonObject) {
        scope.launch {
            operations.withLock {
                gate()?.let { Toast.makeText(service, it, Toast.LENGTH_SHORT).show(); return@withLock }
                activity()
                val result = block()
                if (result["ok"].toString() == "false") Toast.makeText(service, result["error"].toString(), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun prepareControlsDrag() {
        val layout = controlParams ?: return
        // Keep fractional coordinates across frames; read the window anchor only on pointer down.
        dragLayoutX = layout.x.toFloat()
        dragLayoutY = layout.y.toFloat()
        controlsDragging = true
    }

    private fun moveControls(previousX: Float, previousY: Float, x: Float, y: Float,
        activePointerId: Long, pointerId: Long) {
        if (activePointerId != pointerId) return
        val view = controls ?: return
        val layout = controlParams ?: return
        // Follow the pointer immediately. Clamp and optional edge snap happen once on release.
        dragLayoutX = recorderDragDelta(dragLayoutX, previousX, x, Int.MIN_VALUE, Int.MAX_VALUE,
            activePointerId, pointerId)
        dragLayoutY = recorderDragDelta(dragLayoutY, previousY, y, Int.MIN_VALUE, Int.MAX_VALUE,
            activePointerId, pointerId)
        layout.x = dragLayoutX.roundToInt()
        layout.y = dragLayoutY.roundToInt()
        runCatching { wm.updateViewLayout(view, layout) }.onFailure {
            Log.w(TAG, "recorder control drag failed", it)
        }
    }

    private fun controlVerticalInsets(view: View): Pair<Int, Int> =
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val insets = wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout(),
            )
            insets.top to insets.bottom
        } else {
            @Suppress("DEPRECATION")
            (view.rootWindowInsets?.systemWindowInsetTop ?: 0) to (view.rootWindowInsets?.systemWindowInsetBottom ?: 0)
        }

    private fun clampControls(snap: Boolean = false) {
        if (controlsDragging) return
        val view = controls ?: return
        val layout = controlParams ?: return
        val bounds = screenBounds()
        val (topInset, bottomInset) = controlVerticalInsets(view)
        val right = (bounds.width() - view.width).coerceAtLeast(0)
        layout.x = layout.x.coerceIn(0, right)
        layout.y = layout.y.coerceIn(topInset, (bounds.height() - view.height - bottomInset).coerceAtLeast(topInset))
        if (snap) layout.x = recorderSnapX(layout.x, right, bounds.width())
        runCatching { wm.updateViewLayout(view, layout) }.onFailure {
            Log.w(TAG, "recorder control layout failed", it)
            close(lost = true)
        }
    }

    private fun snapControls() {
        controlsDragging = false
        val layout = controlParams ?: return
        clampControls(snap = true)
        prefs.edit().putInt("x", layout.x).putInt("y", layout.y).apply()
    }

    private fun removeCapture() {
        val view = capture ?: return
        // Forwarding requires synchronous removal, never an alpha/flag-only input workaround.
        wm.removeViewImmediate(view)
        capture = null
        captureParams = null
    }

    private fun screenBounds(): android.graphics.Rect {
        if (android.os.Build.VERSION.SDK_INT >= 30) return wm.currentWindowMetrics.bounds
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealSize(size)
        return android.graphics.Rect(0, 0, size.x, size.y)
    }

    private fun remove(view: View) {
        runCatching { wm.removeViewImmediate(view) }.onFailure { first ->
            Log.w(TAG, "recorder window removal failed", first)
            // Also remove its input interception if WindowManager rejects removal transiently.
            runCatching {
                val layout = view.layoutParams as WindowManager.LayoutParams
                layout.flags = layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                layout.alpha = 0f
                wm.updateViewLayout(view, layout)
                wm.removeView(view)
            }.onFailure { Log.e(TAG, "recorder window cleanup failed", it) }
        }
    }

    private fun removeWindows() {
        handler.removeCallbacks(idleTimeout)
        removeMaterial()
        suspendedControls = null
        selectedGame = null
        capture?.let { remove(it) }
        capture = null; captureParams = null
        controls?.let { remove(it) }
        controls = null; controlParams = null
        owner?.stop(); owner = null
    }

    @Suppress("DEPRECATION")
    private fun takeMaterialShot() {
        gate()?.let {
            Toast.makeText(service, R.string.material_capture_failed, Toast.LENGTH_SHORT).show()
            return
        }
        if (forwardingActive) {
            Toast.makeText(service, R.string.material_gesture_busy, Toast.LENGTH_SHORT).show()
            return
        }
        val control = controls ?: return
        val layout = controlParams ?: return
        val connection = (service.application as HermesRelayApp).runtime.connectionViewModel
        val connectionId = connection.activeConnectionId.value
        val game = selectedGame
        activity()
        materialCapture = scope.launch(Dispatchers.Main) {
            try {
                wm.removeViewImmediate(control)
                suspendedControls = control to layout
                controls = null
                controlParams = null
                control.disposeComposition()
                removeCapture()

                val display = wm.defaultDisplay
                val rotation = display.rotation
                val bitmap = connection.captureMaterialFrame().getOrThrow()
                val targetPackage = service.foregroundPackageFromWindows().orEmpty()
                val metrics = DisplayMetrics()
                display.getRealMetrics(metrics)
                check(bitmap.width == metrics.widthPixels && bitmap.height == metrics.heightPixels &&
                    display.rotation == rotation
                ) {
                    "Material bitmap ${bitmap.width}x${bitmap.height} at rotation ${rotation * 90} " +
                        "does not match display ${metrics.widthPixels}x${metrics.heightPixels} at rotation ${display.rotation * 90}"
                }
                val (encoded, contextGame) = withContext(Dispatchers.IO) {
                    val png = ByteArrayOutputStream()
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, png)) {
                        throw IOException("Material screenshot PNG encoding failed")
                    }
                    Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP) to
                        (game ?: gameForPackage(targetPackage))
                }
                val meta = MaterialShotMeta(bitmap.width, bitmap.height, rotation * 90, targetPackage,
                    "${Build.MANUFACTURER} ${Build.MODEL}")
                val timestamp = LocalDateTime.now().format(SHOT_TIMESTAMP)
                val shotId = "s$timestamp-${UUID.randomUUID().toString().take(4)}"
                val view = ComposeView(service).apply {
                    val lifecycleOwner = checkNotNull(owner)
                    setViewTreeLifecycleOwner(lifecycleOwner)
                    setViewTreeViewModelStoreOwner(lifecycleOwner)
                    setViewTreeSavedStateRegistryOwner(lifecycleOwner)
                    setContent {
                        MaterialTheme {
                            MaterialAnnotationOverlay(bitmap, encoded, shotId, meta, contextGame, onUpload = { upload ->
                                val client = connection.panelApiClientForConnection(connectionId)
                                if (client != null) client.uploadMaterial(upload)
                                else Result.failure(IOException(service.getString(R.string.material_api_unavailable)))
                            }, onDismiss = ::restoreFromMaterial)
                        }
                    }
                }
                val editorLayout = fullScreenParams().apply {
                    flags = flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                    softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                }
                wm.addView(view, editorLayout)
                materialView = view
                materialParams = editorLayout
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Log.w(TAG, "Material screenshot failed", error)
                Toast.makeText(service, R.string.material_capture_failed, Toast.LENGTH_SHORT).show()
                restoreFromMaterial()
            }
        }
    }

    private fun gameForPackage(packageName: String): String? {
        if (packageName.isBlank()) return null
        return runCatching {
            ScriptRuntime.gamesDeclaration(ScriptCatalog.readContent(service)).entries
                .filter { (game, declaration) ->
                    declaration.packageName == packageName && isValidLocalVisionGame(game)
                }
                .singleOrNull()?.key
        }.onFailure { Log.w(TAG, "Material game context unavailable", it) }.getOrNull()
    }

    private fun removeMaterial() {
        materialCapture?.cancel()
        materialCapture = null
        materialView?.let {
            remove(it)
            it.disposeComposition()
        }
        materialView = null
        materialParams = null
    }

    private fun restoreFromMaterial() {
        removeMaterial()
        val (view, layout) = suspendedControls ?: return
        suspendedControls = null
        if (recorderAuthorityLost()) {
            close(lost = true)
            return
        }
        try {
            if (model.state == GestureRecording.State.RECORDING || model.state == GestureRecording.State.PAUSED) {
                mountCapture()
            }
            wm.addView(view, layout)
            controls = view
            controlParams = layout
            if (service.hasRecorderConfirmation) windowTouchable(view, layout, false, 0f)
            activity()
        } catch (error: Exception) {
            Log.w(TAG, "Recorder controls could not be restored after material capture", error)
            close(lost = true)
            Toast.makeText(service, R.string.material_restore_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun recorderAuthorityLost(): Boolean = ScriptRuntime.isRunning() ||
        !service.isMasterEnabled() || HermesAccessibilityService.instance !== service

    private fun forwardFailed(message: String?) {
        Log.w(TAG, "recorder forward failed: $message")
        Toast.makeText(service, R.string.recorder_forward_failed, Toast.LENGTH_SHORT).show()
    }

    private inner class CaptureView : View(service) {
        private var downX = 0
        private var downY = 0
        private var downMs = 0L
        private var epoch = 0L
        private var record = false
        private var touching = false

        init { setWillNotDraw(false); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        override fun onDraw(canvas: Canvas) { super.onDraw(canvas) }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            activity()
            if (recorderAuthorityLost()) { close(lost = true); return true }
            if (forwardingActive) return true
            if (event.pointerCount != 1) { touching = false; return true }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touching = true
                    downX = event.rawX.roundToInt(); downY = event.rawY.roundToInt()
                    downMs = event.eventTime; epoch = inputEpoch
                    record = model.state == GestureRecording.State.RECORDING
                }
                MotionEvent.ACTION_CANCEL -> touching = false
                MotionEvent.ACTION_UP -> if (touching) {
                    touching = false
                    val up = event.eventTime
                    val gesture = classifyRecordedGesture(downX, downY, event.rawX.roundToInt(), event.rawY.roundToInt(),
                        up - downMs, downMs - startedAt)
                    if (record && epoch == inputEpoch) model.append(gesture, downMs, up)
                    refresh()
                    forwardingActive = true
                    forwarding = scope.launch {
                        try {
                            removeCapture()
                            Log.i(TAG, "session=${model.sessionId} finger_up_ms=$up dispatch_ms=${SystemClock.uptimeMillis()} kind=${gesture.kind}")
                            val result = withTimeout(6_000) {
                                when (gesture.kind) {
                                    "tap" -> service.actionExecutor.tap(gesture.x, gesture.y)
                                    "long_press" -> service.actionExecutor.longPress(gesture.x, gesture.y, null, gesture.durationMs)
                                    else -> service.actionExecutor.swipe(gesture.x, gesture.y, gesture.toX, gesture.toY, gesture.durationMs)
                                }
                            }
                            // Dispatch completion alone does not prove delivery to the game.
                            Log.i(TAG, "session=${model.sessionId} callback_ms=${SystemClock.uptimeMillis()} finger_up_ms=$up ok=${result.ok}")
                            if (!result.ok) forwardFailed(result.error)
                        } catch (timeout: TimeoutCancellationException) {
                            forwardFailed(timeout.message)
                        } catch (cancel: CancellationException) {
                            if (recorderAuthorityLost()) close(lost = true)
                            throw cancel
                        } catch (failure: Exception) {
                            forwardFailed(failure.message)
                        } finally {
                            forwardingActive = false
                            if (recorderAuthorityLost()) {
                                close(lost = true)
                            } else if (controls != null &&
                                (model.state == GestureRecording.State.RECORDING || model.state == GestureRecording.State.PAUSED)) {
                                runCatching {
                                    mountCapture()
                                    // mountCapture creates fresh params. Never reuse the removed window's layout.
                                    val restoredCapture = checkNotNull(capture)
                                    val restoredLayout = checkNotNull(captureParams)
                                    val touchable = !service.hasRecorderConfirmation
                                    windowTouchable(restoredCapture, restoredLayout, touchable, if (touchable) 1f else 0f)
                                }.onFailure { Log.w(TAG, "recorder capture restore failed", it) }
                            }
                        }
                    }
                }
            }
            return true
        }
    }

    companion object {
        private const val TAG = "GestureRecorder"
        private val SHOT_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
    }
}

private class RecorderWindowOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
    override val viewModelStore = ViewModelStore()
    private val controller = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry
    fun start() { controller.performRestore(null); registry.currentState = Lifecycle.State.RESUMED }
    fun stop() { registry.currentState = Lifecycle.State.DESTROYED; viewModelStore.clear() }
}
