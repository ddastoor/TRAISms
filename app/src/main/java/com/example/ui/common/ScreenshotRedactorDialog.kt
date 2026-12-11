package com.example.ui.common

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.NormalizedRedactionRect
import com.example.domain.ScreenshotRedactorEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val DRAFT_BOX_FILL_ALPHA = 0.65f
private const val CANVAS_BACKDROP_COLOR = 0xFF101216

/**
 * Full-screen 100% offline Screenshot Redactor dialog.
 * Lets the user drag solid opaque blackout boxes over sensitive SMS numbers/OTPs/text,
 * undo/clear boxes, apply an EXIF-stripped redacted PNG for sharing, or save it to Photos
 * for 1-tap attachment in GitHub's issue editor.
 */
@Composable
fun ScreenshotRedactorDialog(
    sourceUri: Uri,
    onDismiss: () -> Unit,
    onRedactionApplied: (redactedCacheUri: Uri, savedToPhotos: Boolean) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    initialBitmapOverride: Bitmap? = null,
    onSaveToCacheOverride: ((Bitmap) -> Uri?)? = null,
    onSaveToGalleryOverride: ((Bitmap) -> Uri?)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var loadedBitmap by remember(sourceUri, initialBitmapOverride) {
        mutableStateOf(initialBitmapOverride)
    }
    var isLoading by remember(sourceUri, initialBitmapOverride) {
        mutableStateOf(initialBitmapOverride == null)
    }
    var isSaving by remember { mutableStateOf(false) }

    val committedRects = remember(sourceUri) { mutableStateListOf<NormalizedRedactionRect>() }
    var activeDraftRect by remember(sourceUri) { mutableStateOf<NormalizedRedactionRect?>(null) }

    LaunchedEffect(sourceUri, initialBitmapOverride) {
        if (initialBitmapOverride == null) {
            isLoading = true
            val decoded = withContext(Dispatchers.IO) {
                ScreenshotRedactorEngine.loadSafeBitmapForRedaction(context, sourceUri)
            }
            loadedBitmap = decoded
            isLoading = false
        }
    }

    fun exportRedacted(alsoSaveToGallery: Boolean) {
        val source = loadedBitmap ?: return
        if (isSaving) return
        isSaving = true
        scope.launch {
            val rectsSnapshot = committedRects.toList()
            val (cacheUri, galleryUri) = withContext(Dispatchers.IO) {
                val rendered = ScreenshotRedactorEngine.renderRedactedBitmap(source, rectsSnapshot)
                val cached = onSaveToCacheOverride?.invoke(rendered)
                    ?: ScreenshotRedactorEngine.saveRedactedPngToCache(context, rendered)
                val saved = if (alsoSaveToGallery) {
                    onSaveToGalleryOverride?.invoke(rendered)
                        ?: ScreenshotRedactorEngine.saveRedactedPngToGallery(context, rendered)
                } else {
                    null
                }
                cached to saved
            }
            isSaving = false
            if (cacheUri != null) {
                if (alsoSaveToGallery) {
                    if (galleryUri != null) {
                        onShowMessage("Redacted copy saved to Photos/MySms — ready to attach in GitHub")
                    } else {
                        onShowMessage("Redacted copy ready for Share (saving to Photos requires Android 10+)")
                    }
                } else {
                    onShowMessage("Screenshot redacted & EXIF stripped")
                }
                onRedactionApplied(cacheUri, galleryUri != null)
            } else {
                onShowMessage("Unable to save redacted screenshot")
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            color = Color(CANVAS_BACKDROP_COLOR),
            modifier = modifier
                .fillMaxSize()
                .testTag("screenshot_redactor_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                RedactorTopBar(
                    canUndo = committedRects.isNotEmpty() && !isSaving,
                    canClear = committedRects.isNotEmpty() && !isSaving,
                    onUndo = {
                        if (committedRects.isNotEmpty()) {
                            committedRects.removeAt(committedRects.lastIndex)
                        }
                    },
                    onClear = { committedRects.clear() },
                    onClose = { if (!isSaving) onDismiss() }
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    when {
                        isLoading -> CircularProgressIndicator(color = Color.White)
                        loadedBitmap == null -> {
                            Text(
                                text = "Could not load the selected image for redaction.",
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.testTag("redactor_load_error_text")
                            )
                        }
                        else -> {
                            RedactorInteractiveCanvas(
                                bitmap = loadedBitmap!!,
                                committedRects = committedRects,
                                activeDraftRect = activeDraftRect,
                                onDraftChange = { activeDraftRect = it },
                                onCommitRect = { rect ->
                                    val normalized = rect.normalized()
                                    if (normalized.isMeaningful()) {
                                        committedRects.add(normalized)
                                    }
                                    activeDraftRect = null
                                }
                            )
                        }
                    }
                }

                RedactorBottomBar(
                    redactionCount = committedRects.size,
                    // With nothing blacked out, "Apply"/"Save" would mark an untouched screenshot as redacted,
                    // skipping the redact-first warning before it is copied to public Photos for a GitHub issue.
                    enabled = loadedBitmap != null && !isSaving && committedRects.isNotEmpty(),
                    onSaveToPhotos = { exportRedacted(alsoSaveToGallery = true) },
                    onApply = { exportRedacted(alsoSaveToGallery = false) }
                )
            }
        }
    }
}

@Composable
private fun RedactorTopBar(
    canUndo: Boolean,
    canClear: Boolean,
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        IconButton(
            onClick = onClose,
            modifier = Modifier.testTag("redactor_close_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Close redactor",
                tint = Color.White
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Redact Screenshot",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Drag to black out sensitive info",
                color = Color.White.copy(alpha = 0.78f),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onUndo,
            enabled = canUndo,
            modifier = Modifier.testTag("redactor_undo_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.Undo,
                contentDescription = "Undo last blackout box",
                tint = if (canUndo) Color.White else Color.White.copy(alpha = 0.35f)
            )
        }
        IconButton(
            onClick = onClear,
            enabled = canClear,
            modifier = Modifier.testTag("redactor_clear_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.DeleteSweep,
                contentDescription = "Clear all blackout boxes",
                tint = if (canClear) Color.White else Color.White.copy(alpha = 0.35f)
            )
        }
    }
}

@Composable
private fun RedactorInteractiveCanvas(
    bitmap: Bitmap,
    committedRects: List<NormalizedRedactionRect>,
    activeDraftRect: NormalizedRedactionRect?,
    onDraftChange: (NormalizedRedactionRect?) -> Unit,
    onCommitRect: (NormalizedRedactionRect) -> Unit
) {
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val fittedBounds = remember(containerSize, bitmap.width, bitmap.height) {
        computeFittedImageBounds(
            containerW = containerSize.width.toFloat(),
            containerH = containerSize.height.toFloat(),
            imageW = bitmap.width.toFloat(),
            imageH = bitmap.height.toFloat()
        )
    }

    var dragStartNormalized by remember { mutableStateOf<Offset?>(null) }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(fittedBounds) {
                var liveDraft: NormalizedRedactionRect? = null
                detectDragGestures(
                    onDragStart = { pos ->
                        val start = mapToNormalizedImagePoint(pos, fittedBounds)
                        dragStartNormalized = start
                        val initial = NormalizedRedactionRect(start.x, start.y, start.x, start.y)
                        liveDraft = initial
                        onDraftChange(initial)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val start = dragStartNormalized ?: return@detectDragGestures
                        val current = mapToNormalizedImagePoint(change.position, fittedBounds)
                        val updated = NormalizedRedactionRect(start.x, start.y, current.x, current.y)
                        liveDraft = updated
                        onDraftChange(updated)
                    },
                    onDragEnd = {
                        val draft = liveDraft
                        liveDraft = null
                        dragStartNormalized = null
                        if (draft != null) {
                            onCommitRect(draft)
                        } else {
                            onDraftChange(null)
                        }
                    },
                    onDragCancel = {
                        liveDraft = null
                        dragStartNormalized = null
                        onDraftChange(null)
                    }
                )
            }
            .testTag("redactor_canvas")
    ) {
        if (fittedBounds.width <= 0f || fittedBounds.height <= 0f) return@Canvas

        drawImage(
            image = imageBitmap,
            dstOffset = IntOffset(fittedBounds.left.roundToInt(), fittedBounds.top.roundToInt()),
            dstSize = IntSize(fittedBounds.width.roundToInt(), fittedBounds.height.roundToInt())
        )

        committedRects.forEach { raw ->
            val norm = raw.normalized()
            val topLeft = Offset(
                x = fittedBounds.left + norm.left * fittedBounds.width,
                y = fittedBounds.top + norm.top * fittedBounds.height
            )
            val rectSize = Size(
                width = (norm.right - norm.left) * fittedBounds.width,
                height = (norm.bottom - norm.top) * fittedBounds.height
            )
            drawRect(color = Color.Black, topLeft = topLeft, size = rectSize)
            drawRect(
                color = Color.White.copy(alpha = 0.45f),
                topLeft = topLeft,
                size = rectSize,
                style = Stroke(width = 1.5f)
            )
        }

        activeDraftRect?.normalized()?.let { norm ->
            val topLeft = Offset(
                x = fittedBounds.left + norm.left * fittedBounds.width,
                y = fittedBounds.top + norm.top * fittedBounds.height
            )
            val rectSize = Size(
                width = (norm.right - norm.left) * fittedBounds.width,
                height = (norm.bottom - norm.top) * fittedBounds.height
            )
            drawRect(
                color = Color.Black.copy(alpha = DRAFT_BOX_FILL_ALPHA),
                topLeft = topLeft,
                size = rectSize
            )
            drawRect(
                color = Color(0xFF90CAF9),
                topLeft = topLeft,
                size = rectSize,
                style = Stroke(width = 2.5f)
            )
        }
    }
}

@Composable
private fun RedactorBottomBar(
    redactionCount: Int,
    enabled: Boolean,
    onSaveToPhotos: () -> Unit,
    onApply: () -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = when (redactionCount) {
                0 -> "Drag on the screenshot to draw blackout boxes (original photo is never modified)"
                1 -> "1 area blacked out • EXIF metadata will be stripped"
                else -> "$redactionCount areas blacked out • EXIF metadata will be stripped"
            },
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.testTag("redactor_count_text")
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onSaveToPhotos,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 46.dp)
                    .testTag("redactor_save_photos_button")
            ) {
                Icon(Icons.Outlined.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save Photo", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Button(
                onClick = onApply,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 46.dp)
                    .testTag("redactor_apply_button")
            ) {
                Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Apply", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private data class FittedImageBounds(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
)

private fun computeFittedImageBounds(
    containerW: Float,
    containerH: Float,
    imageW: Float,
    imageH: Float
): FittedImageBounds {
    if (containerW <= 0f || containerH <= 0f || imageW <= 0f || imageH <= 0f) {
        return FittedImageBounds(0f, 0f, 0f, 0f)
    }
    val scale = minOf(containerW / imageW, containerH / imageH)
    val drawW = imageW * scale
    val drawH = imageH * scale
    return FittedImageBounds(
        left = (containerW - drawW) / 2f,
        top = (containerH - drawH) / 2f,
        width = drawW,
        height = drawH
    )
}

private fun mapToNormalizedImagePoint(point: Offset, bounds: FittedImageBounds): Offset {
    if (bounds.width <= 0f || bounds.height <= 0f) return Offset.Zero
    val nx = ((point.x - bounds.left) / bounds.width).coerceIn(0f, 1f)
    val ny = ((point.y - bounds.top) / bounds.height).coerceIn(0f, 1f)
    return Offset(nx, ny)
}
