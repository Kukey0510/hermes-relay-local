package com.hermesandroid.relay.accessibility

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.axiomlabs.hermesrelay.localvision.isValidLocalVisionGame
import com.hermesandroid.relay.R
import com.hermesandroid.relay.network.upstream.models.MaterialAnnotation
import com.hermesandroid.relay.network.upstream.models.MaterialAnnotation.Point
import com.hermesandroid.relay.network.upstream.models.MaterialAnnotation.Rect
import com.hermesandroid.relay.network.upstream.models.MaterialAnnotations
import com.hermesandroid.relay.network.upstream.models.MaterialShotMeta
import com.hermesandroid.relay.network.upstream.models.MaterialUpload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun MaterialAnnotationOverlay(
    bitmap: Bitmap,
    pngBase64: String,
    shotId: String,
    meta: MaterialShotMeta,
    contextGame: String?,
    onUpload: suspend (MaterialUpload) -> Result<Unit>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var game by remember { mutableStateOf(contextGame.orEmpty()) }
    var boxMode by remember { mutableStateOf(false) }
    var corner by remember { mutableStateOf<Point?>(null) }
    var items by remember { mutableStateOf(emptyList<MaterialAnnotation>()) }
    var uploading by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        MaterialImage(
            bitmap = bitmap,
            items = items,
            corner = corner,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            inputEnabled = !uploading,
        ) { point ->
            if (!boxMode) {
                items = items + point
            } else {
                val first = corner
                if (first == null) {
                    corner = point
                } else {
                    val rect = materialRect(first, point)
                    if (rect != null) {
                        items = items + rect
                        corner = null
                    } else {
                        Toast.makeText(context, R.string.material_distinct_corner, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = !boxMode,
                    onClick = {
                        boxMode = false
                        corner = null
                    },
                    label = { Text(stringResource(R.string.material_point)) },
                    enabled = !uploading,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                )
                FilterChip(
                    selected = boxMode,
                    onClick = { boxMode = true },
                    label = { Text(stringResource(R.string.material_rect)) },
                    enabled = !uploading,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                )
                if (contextGame == null) {
                    OutlinedTextField(
                        value = game,
                        onValueChange = { game = it },
                        label = { Text(stringResource(R.string.material_game)) },
                        singleLine = true,
                        enabled = !uploading,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { if (corner != null) corner = null else items = items.dropLast(1) },
                    enabled = !uploading && (corner != null || items.isNotEmpty()),
                    modifier = Modifier.size(48.dp),
                ) { Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.material_undo)) }
                IconButton(
                    onClick = {
                        items = emptyList()
                        corner = null
                    },
                    enabled = !uploading && (items.isNotEmpty() || corner != null),
                    modifier = Modifier.size(48.dp),
                ) { Icon(Icons.Default.Delete, stringResource(R.string.material_clear)) }
                Button(
                    onClick = {
                        val selectedGame = game.trim()
                        if (!isValidLocalVisionGame(selectedGame)) {
                            Toast.makeText(context, R.string.material_game_required, Toast.LENGTH_SHORT).show()
                        } else if (!uploading) {
                            uploading = true
                            val annotations = MaterialAnnotations(version = 1, items = items)
                            scope.launch {
                                try {
                                    onUpload(MaterialUpload(selectedGame, shotId, meta, annotations, pngBase64)).getOrThrow()
                                    Toast.makeText(context, R.string.material_uploaded, Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (error: Exception) {
                                    Log.w("MaterialAnnotation", "Material upload failed", error)
                                    val message = error.localizedMessage?.takeIf { it.isNotBlank() }?.take(160)
                                        ?: error.javaClass.simpleName
                                    Toast.makeText(context, context.getString(R.string.material_upload_failed, message),
                                        Toast.LENGTH_LONG).show()
                                } finally {
                                    uploading = false
                                }
                            }
                        }
                    },
                    enabled = !uploading,
                    modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp),
                ) {
                    Text(stringResource(if (uploading) R.string.material_uploading else R.string.material_upload))
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, stringResource(R.string.material_cancel))
                }
            }
        }
    }
}

@Composable
private fun MaterialImage(
    bitmap: Bitmap,
    items: List<MaterialAnnotation>,
    corner: Point?,
    modifier: Modifier,
    inputEnabled: Boolean,
    onTap: (Point) -> Unit,
) {
    val currentOnTap by rememberUpdatedState(onTap)
    val imagePaint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val markPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    Canvas(modifier.pointerInput(bitmap, inputEnabled) {
        if (!inputEnabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            do {
                val event = awaitPointerEvent()
                val change = event.changes.singleOrNull() ?: return@awaitEachGesture
                if (change.isConsumed || change.id != down.id ||
                    (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                ) return@awaitEachGesture
                change.consume()
                if (!change.pressed) {
                    val fit = MaterialImageFit(bitmap.width, bitmap.height, size.width, size.height)
                    currentOnTap(fit.toImage(change.position.x, change.position.y))
                }
            } while (change.pressed)
        }
    }) {
        if (size.width <= 0 || size.height <= 0) return@Canvas
        val fit = MaterialImageFit(bitmap.width, bitmap.height, size.width.toInt(), size.height.toInt())
        val canvas = drawContext.canvas.nativeCanvas
        canvas.drawBitmap(bitmap, null, RectF(fit.offsetX, fit.offsetY,
            fit.displayX(bitmap.width), fit.displayY(bitmap.height)), imagePaint)

        val arm = 5.dp.toPx()
        val ink = 0xFFFFD54F.toInt()
        markPaint.strokeWidth = 1.5.dp.toPx()
        markPaint.textSize = 13.dp.toPx()
        for ((index, item) in (items + listOfNotNull(corner)).withIndex()) {
            val (x, y) = when (item) {
                is Point -> fit.displayX(item.x) to fit.displayY(item.y)
                is Rect -> fit.displayX(item.x) to fit.displayY(item.y)
            }
            markPaint.style = Paint.Style.FILL
            markPaint.color = ink
            when (item) {
                is Point -> {
                    canvas.drawLine(x - arm, y, x + arm, y, markPaint)
                    canvas.drawLine(x, y - arm, x, y + arm, markPaint)
                }
                is Rect -> {
                    val right = fit.displayX(item.x + item.w)
                    val bottom = fit.displayY(item.y + item.h)
                    markPaint.color = 0x44FFD54F
                    canvas.drawRect(x, y, right, bottom, markPaint)
                    markPaint.color = ink
                    markPaint.style = Paint.Style.STROKE
                    canvas.drawRect(x, y, right, bottom, markPaint)
                    markPaint.style = Paint.Style.FILL
                }
            }
            val label = (index + 1).toString()
            val labelX = (x + arm + 2.dp.toPx()).coerceIn(0f, (size.width - markPaint.measureText(label)).coerceAtLeast(0f))
            val labelY = (y - arm).coerceIn(markPaint.textSize.coerceAtMost(size.height), size.height)
            markPaint.setShadowLayer(2.dp.toPx(), 0f, 0f, android.graphics.Color.BLACK)
            canvas.drawText(label, labelX, labelY, markPaint)
            markPaint.clearShadowLayer()
        }
    }
}
