package com.hermesandroid.relay.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hermesandroid.relay.R
import com.hermesandroid.relay.ui.scripts.*
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun LazyListScope.ManualSteps(manual: ScriptManual, assetsDir: File) {
    item {
        Text(stringResource(R.string.manual_version, manual.version.take(8),
            manual.generatedAt.take(19).replace('T', ' ')), style = MaterialTheme.typography.bodySmall)
    }
    manual.steps.forEach { node ->
        item { ManualNodeView(node, assetsDir, 0) }
    }
    if (manual.pages.isNotEmpty()) {
        item { Text(stringResource(R.string.manual_pages), style = MaterialTheme.typography.titleMedium) }
        manual.pages.forEach { (name, page) ->
            item { ManualPage(page.title.ifBlank { name }, page, assetsDir) }
        }
    }
}

@Composable
private fun ManualNodeView(node: ManualNode, dir: File, depth: Int) {
    val indent = Modifier.fillMaxWidth().padding(start = (minOf(depth, 3) * 12).dp)
    if (node.kind == "wait") {
        Text("⏳ ${node.title}", indent, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
        return
    }
    val accent = when (node.kind) {
        "page", "probe", "if_page", "wait_stable" -> Color(0xFF009688)
        "tap", "tap_template", "swipe" -> Color(0xFF3985DA)
        "loop", "branch", "if_var", "ask_server" -> Color(0xFFE58A32)
        else -> Color.Gray
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(indent) {
        Column(Modifier.fillMaxWidth().background(accent).padding(start = 4.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(node.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            ManualLines(node.lines)
            node.images.forEach { ManualThumbnail(dir, it) }
            if (node.children.isNotEmpty()) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) stringResource(R.string.manual_collapse)
                        else stringResource(R.string.manual_expand, node.children.size))
                }
            }
        }
    }
    if (expanded) node.children.forEach { ManualNodeView(it, dir, depth + 1) }
    if (node.then.isNotEmpty()) {
        Text(node.thenLabel ?: stringResource(R.string.manual_then), indent, fontWeight = FontWeight.SemiBold)
        node.then.forEach { ManualNodeView(it, dir, depth + 1) }
    }
    if (node.otherwise.isNotEmpty()) {
        Text(node.elseLabel ?: stringResource(R.string.manual_else), indent, fontWeight = FontWeight.SemiBold)
        node.otherwise.forEach { ManualNodeView(it, dir, depth + 1) }
    }
}

@Composable
private fun ManualLines(lines: List<String>) {
    lines.forEach { Text("· $it", style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun ManualPage(title: String, page: PageDoc, dir: File) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(12.dp)) {
            Text(if (expanded) "▾ $title" else "▸ $title", style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.manual_need, page.need), style = MaterialTheme.typography.bodySmall)
        }
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ManualLines(page.lines)
                page.schematic?.let { ManualThumbnail(dir, ManualImage(it, title)) }
                page.checks.forEach { check ->
                    Text(check.line, style = MaterialTheme.typography.bodySmall)
                    check.asset?.let { ManualThumbnail(dir, ManualImage(it, check.line), showCaption = false) }
                }
            }
        }
    }
}

@Composable
private fun ManualThumbnail(dir: File, image: ManualImage, showCaption: Boolean = true) {
    val file = File(dir, image.asset)
    val bitmap by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
        }
    }
    var open by remember(file) { mutableStateOf(false) }
    val ratio = if (image.w > 0 && image.h > 0) image.w.toFloat() / image.h else 2.3f
    val frame = Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(8.dp))
    val loaded = bitmap
    if (loaded == null) {
        Box(frame.background(Color.Gray))
    } else {
        Image(loaded, image.caption, frame.clickable { open = true })
        if (open) ManualViewer(loaded, image.caption) { open = false }
    }
    if (showCaption && image.caption.isNotBlank()) {
        Text(image.caption, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ManualViewer(bitmap: ImageBitmap, caption: String, close: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var angle by remember { mutableFloatStateOf(0f) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 8f)
        offset += pan
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(caption, Modifier.weight(1f).padding(start = 12.dp), color = Color.White)
                TextButton(onClick = { angle += 90f }) {
                    Text(stringResource(R.string.manual_rotate), color = Color.White)
                }
                TextButton(onClick = close) { Text(stringResource(R.string.manual_close), color = Color.White) }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clipToBounds()
                .transformable(transform).pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        scale = 1f
                        offset = Offset.Zero
                        angle = 0f
                    })
                }, contentAlignment = Alignment.Center) {
                val rotated = angle % 180f != 0f
                val width = if (rotated) bitmap.height else bitmap.width
                val height = if (rotated) bitmap.width else bitmap.height
                val fit = minOf(constraints.maxWidth.toFloat() / width, constraints.maxHeight.toFloat() / height)
                val original = minOf(constraints.maxWidth.toFloat() / bitmap.width,
                    constraints.maxHeight.toFloat() / bitmap.height)
                Image(bitmap, caption, Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale * fit / original
                    scaleY = scaleX
                    rotationZ = angle
                    translationX = offset.x
                    translationY = offset.y
                })
            }
        }
    }
}
