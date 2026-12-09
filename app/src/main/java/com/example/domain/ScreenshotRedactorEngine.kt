package com.example.domain

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Resolution-independent redaction rectangle in normalized `[0f, 1f]` image coordinates.
 */
data class NormalizedRedactionRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    fun normalized(): NormalizedRedactionRect {
        val l = min(left, right).coerceIn(0f, 1f)
        val r = max(left, right).coerceIn(0f, 1f)
        val t = min(top, bottom).coerceIn(0f, 1f)
        val b = max(top, bottom).coerceIn(0f, 1f)
        return NormalizedRedactionRect(left = l, top = t, right = r, bottom = b)
    }

    fun isMeaningful(minFraction: Float = MIN_MEANINGFUL_FRACTION): Boolean {
        val norm = normalized()
        return abs(norm.right - norm.left) >= minFraction &&
            abs(norm.bottom - norm.top) >= minFraction
    }

    companion object {
        const val MIN_MEANINGFUL_FRACTION: Float = 0.01f
    }
}

/**
 * 100% offline screenshot redaction engine:
 * - Decodes picked screenshots with safe downsampling to prevent OOM.
 * - Paints irreversible solid blackout boxes onto a fresh ARGB_8888 bitmap.
 * - Writes clean PNG output (stripping all original EXIF metadata).
 * - Saves to private FileProvider cache (for Share) and optionally Pictures/MySms via
 *   zero-permission MediaStore on Android 10+ (so it appears first in GitHub's gallery picker).
 */
object ScreenshotRedactorEngine {
    const val DEFAULT_MAX_DIMENSION_PX: Int = 2048
    private const val EXPORTS_SUBDIR: String = "exports"
    private const val REDACTED_FILE_PREFIX: String = "redacted_screenshot_"
    private const val MAX_CACHE_AGE_MS: Long = 24L * 60L * 60L * 1000L
    private const val PNG_QUALITY: Int = 100

    fun computeInSampleSize(srcWidth: Int, srcHeight: Int, maxDimensionPx: Int): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || maxDimensionPx <= 0) return 1
        var sample = 1
        val largest = max(srcWidth, srcHeight)
        while (largest / (sample * 2) >= maxDimensionPx) {
            sample *= 2
        }
        return sample
    }

    fun loadSafeBitmapForRedaction(
        context: Context,
        uri: Uri,
        maxDimensionPx: Int = DEFAULT_MAX_DIMENSION_PX
    ): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return null

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val largest = max(decoded.width, decoded.height)
        if (largest <= maxDimensionPx) {
            decoded
        } else {
            val scale = maxDimensionPx.toFloat() / largest.toFloat()
            val targetW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
            if (scaled != decoded) {
                decoded.recycle()
            }
            scaled
        }
    }.getOrNull()

    /**
     * Produces a fresh immutable-content copy with irreversible opaque blackout boxes drawn.
     */
    fun renderRedactedBitmap(
        source: Bitmap,
        rects: List<NormalizedRedactionRect>,
        fillColor: Int = Color.BLACK
    ): Bitmap {
        val output = Bitmap.createBitmap(
            source.width.coerceAtLeast(1),
            source.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(output)
        canvas.drawBitmap(source, 0f, 0f, null)

        if (rects.isNotEmpty()) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = fillColor
            }
            val w = output.width.toFloat()
            val h = output.height.toFloat()
            rects.forEach { rawRect ->
                val norm = rawRect.normalized()
                if (norm.isMeaningful()) {
                    canvas.drawRect(
                        norm.left * w,
                        norm.top * h,
                        norm.right * w,
                        norm.bottom * h,
                        paint
                    )
                }
            }
        }
        return output
    }

    /**
     * Writes a fresh EXIF-stripped PNG into the FileProvider-exposed `cacheDir/exports/` directory.
     */
    fun saveRedactedPngToCache(
        context: Context,
        bitmap: Bitmap,
        nowMillis: Long = System.currentTimeMillis()
    ): Uri? = runCatching {
        val dir = File(context.cacheDir, EXPORTS_SUBDIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        pruneOldRedactedCacheFiles(dir, nowMillis)
        val outFile = File(dir, "${REDACTED_FILE_PREFIX}$nowMillis.png")
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, fos)
            fos.flush()
        }
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.mmsfileprovider",
            outFile
        )
    }.getOrNull()

    /**
     * Saves a clean EXIF-stripped PNG copy to `Pictures/MySms` via zero-permission MediaStore
     * on Android 10+ (API 29+), making it immediately visible at the top of the system photo picker
     * when tapping "Attach files" in GitHub's issue editor.
     */
    fun saveRedactedPngToGallery(
        context: Context,
        bitmap: Bitmap,
        nowMillis: Long = System.currentTimeMillis()
    ): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val filename = "MySms_Redacted_$nowMillis.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MySms")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val insertedUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return null
            val wrote = runCatching {
                resolver.openOutputStream(insertedUri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
                    out.flush()
                } ?: error("Output stream unavailable")
                true
            }.getOrDefault(false)
            if (!wrote) {
                resolver.delete(insertedUri, null, null)
                return null
            }
            val publishValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(insertedUri, publishValues, null, null)
            insertedUri
        }.getOrNull()
    }

    private fun pruneOldRedactedCacheFiles(dir: File, nowMillis: Long) {
        val cutoff = nowMillis - MAX_CACHE_AGE_MS
        dir.listFiles()?.forEach { file ->
            if (file.name.startsWith(REDACTED_FILE_PREFIX) && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }
}
