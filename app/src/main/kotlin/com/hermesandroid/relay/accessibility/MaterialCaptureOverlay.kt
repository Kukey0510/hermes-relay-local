package com.hermesandroid.relay.accessibility

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
class MaterialCaptureOverlay(private val service: HermesAccessibilityService) {
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = service.getSharedPreferences("gesture_recorder", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var controls: ComposeView? = null
    private var controlParams: WindowManager.LayoutParams? = null
    private var owner: MaterialWindowOwner? = null
    private var suspendedControls: Pair<ComposeView, WindowManager.LayoutParams>? = null
    private var materialCapture: Job? = null
    private var materialView: ComposeView? = null
    private var materialParams: WindowManager.LayoutParams? = null
    private var selectedGame: String? = null
    private var controlsDragging = false
    private var dragLayoutX = 0f
    private var dragLayoutY = 0f
    private val idleTimeout = Runnable { close() }

    val hasWindows: Boolean get() = controls != null || suspendedControls != null || materialView != null

    fun showControls(game: String? = null): String? {
        gate()?.let { return it }
        return try {
            selectedGame = game?.takeIf(::isValidLocalVisionGame)
            mountControls()
            activity()
            null
        } catch (failure: Exception) {
            Log.w(TAG, "Material capture controls unavailable", failure)
            close()
            "overlay_unavailable"
        }
    }

    private fun gate(): String? = when {
        ScriptRuntime.isRunning() -> "script_running"
        !service.isMasterEnabled() -> "bridge_disabled"
        service.hasMaterialConfirmation -> "confirmation_pending"
        service.hasMaterialScreenReads -> "screen_busy"
        suspendedControls != null || materialCapture?.isActive == true -> "material_capture_active"
        else -> null
    }

    fun suspendForConfirmation() {
        if (materialCapture?.isActive == true && materialView == null) restoreFromMaterial()
        windowTouchable(controls, controlParams, false, 0f)
        materialParams?.let { it.flags = it.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE }
        windowTouchable(materialView, materialParams, false, 0f)
        materialView?.visibility = View.GONE
    }

    fun restoreAfterConfirmation() {
        if (authorityLost()) return
        windowTouchable(controls, controlParams, true, 0.9f)
        materialParams?.let { it.flags = it.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() }
        materialView?.visibility = View.VISIBLE
        windowTouchable(materialView, materialParams, true, 1f)
    }

    suspend fun prepareForScript() {
        val pendingCapture = materialCapture
        close()
        pendingCapture?.join()
    }

    private fun windowTouchable(view: View?, layout: WindowManager.LayoutParams?, touchable: Boolean, alpha: Float) {
        if (view == null || layout == null) return
        layout.flags = if (touchable) layout.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        layout.alpha = alpha
        runCatching { wm.updateViewLayout(view, layout) }.onFailure {
            Log.w(TAG, "material capture window layout failed", it)
        }
    }

    fun destroy() {
        close()
        scope.cancel()
    }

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
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }

    private fun mountControls() {
        if (controls != null) return
        val lifecycleOwner = MaterialWindowOwner()
        owner = lifecycleOwner
        lifecycleOwner.start()
        val view = ComposeView(service).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme {
                    Row(
                        Modifier.background(Color(0xDD222222), RoundedCornerShape(16.dp)).pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                prepareControlsDrag()
                                var totalX = 0f
                                var totalY = 0f
                                var dragging = false
                                try {
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        totalX += change.position.x - change.previousPosition.x
                                        totalY += change.position.y - change.previousPosition.y
                                        if (hypot(totalX.toDouble(), totalY.toDouble()) > 12.dp.toPx()) dragging = true
                                        if (dragging) {
                                            moveControls(change.previousPosition.x, change.previousPosition.y,
                                                change.position.x, change.position.y, down.id.value, change.id.value)
                                            change.consume()
                                        }
                                    } while (change.pressed)
                                } finally {
                                    if (dragging) snapControls() else controlsDragging = false
                                }
                                if (controls != null) activity()
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = ::takeMaterialShot) {
                            Text(stringResource(R.string.material_capture), color = Color.White)
                        }
                        IconButton(modifier = Modifier.size(44.dp), onClick = ::close) {
                            Icon(Icons.Default.Close, stringResource(R.string.common_close), tint = Color.White)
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
        wm.addView(view, layout)
        controls = view
        controlParams = layout
        view.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) clampControls()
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
            Log.w(TAG, "material capture control drag failed", it)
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
            Log.w(TAG, "material capture control layout failed", it)
            close()
        }
    }

    private fun snapControls() {
        controlsDragging = false
        val layout = controlParams ?: return
        clampControls(snap = true)
        prefs.edit().putInt("x", layout.x).putInt("y", layout.y).apply()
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
            Log.w(TAG, "material capture window removal failed", first)
            // Also remove its input interception if WindowManager rejects removal transiently.
            runCatching {
                val layout = view.layoutParams as WindowManager.LayoutParams
                layout.flags = layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                layout.alpha = 0f
                wm.updateViewLayout(view, layout)
                wm.removeView(view)
            }.onFailure { Log.e(TAG, "material capture window cleanup failed", it) }
        }
    }

    fun close() {
        handler.removeCallbacks(idleTimeout)
        removeMaterial()
        suspendedControls = null
        selectedGame = null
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
        val control = controls ?: return
        val layout = controlParams ?: return
        val connection = (service.application as HermesRelayApp).runtime.connectionViewModel
        val connectionId = connection.activeConnectionId.value
        val game = selectedGame
        activity()
        materialCapture = scope.launch(Dispatchers.Main) {
            if (ScriptRuntime.isRunning()) return@launch
            try {
                wm.removeViewImmediate(control)
                suspendedControls = control to layout
                controls = null
                controlParams = null
                control.disposeComposition()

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
        if (authorityLost()) {
            close()
            return
        }
        try {
            wm.addView(view, layout)
            controls = view
            controlParams = layout
            if (service.hasMaterialConfirmation) windowTouchable(view, layout, false, 0f)
            activity()
        } catch (error: Exception) {
            Log.w(TAG, "Material capture controls could not be restored after material capture", error)
            close()
            Toast.makeText(service, R.string.material_restore_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun authorityLost(): Boolean = ScriptRuntime.isRunning() ||
        !service.isMasterEnabled() || HermesAccessibilityService.instance !== service

    companion object {
        private const val TAG = "MaterialCaptureOverlay"
        private val SHOT_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
    }
}

private class MaterialWindowOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
    override val viewModelStore = ViewModelStore()
    private val controller = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry
    fun start() { controller.performRestore(null); registry.currentState = Lifecycle.State.RESUMED }
    fun stop() { registry.currentState = Lifecycle.State.DESTROYED; viewModelStore.clear() }
}
