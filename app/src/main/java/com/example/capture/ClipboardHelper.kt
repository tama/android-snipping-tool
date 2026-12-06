package com.example.capture

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import androidx.compose.ui.unit.IntSize
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.R
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class CopiedSnip(
    val uri: Uri,
    val pixelSize: IntSize,
)

/**
 * Crops the selected screen region and writes it as a lossless PNG to the app's
 * FileProvider-backed cache directory, then places the content URI onto Android's system clipboard.
 */
object ClipboardHelper {

    private const val SNIPS_DIR_NAME = "snips"
    private const val MAX_CACHED_SNIPS = 5

    suspend fun cropAndCopyToClipboard(
        context: Context,
        sourceBitmap: Bitmap,
        cropRect: Rect,
    ): Result<CopiedSnip> = runCatching {
        val clampedLeft = cropRect.left.coerceIn(0, sourceBitmap.width - 1)
        val clampedTop = cropRect.top.coerceIn(0, sourceBitmap.height - 1)
        val clampedRight = cropRect.right.coerceIn(clampedLeft + 1, sourceBitmap.width)
        val clampedBottom = cropRect.bottom.coerceIn(clampedTop + 1, sourceBitmap.height)

        val cropWidth = clampedRight - clampedLeft
        val cropHeight = clampedBottom - clampedTop

        val uri = withContext(Dispatchers.IO) {
            val cropped = Bitmap.createBitmap(
                sourceBitmap,
                clampedLeft,
                clampedTop,
                cropWidth,
                cropHeight,
            )

            val snipsDir = File(context.cacheDir, SNIPS_DIR_NAME).apply { mkdirs() }
            val outFile = File(snipsDir, "snip_${System.currentTimeMillis()}.png")

            FileOutputStream(outFile).use { stream ->
                if (!cropped.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    error("Failed to compress cropped bitmap to PNG")
                }
            }

            if (cropped !== sourceBitmap) {
                cropped.recycle()
            }

            pruneOldSnips(snipsDir)

            FileProvider.getUriForFile(
                context,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                outFile,
            )
        }

        withContext(Dispatchers.Main) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipData = ClipData.newUri(
                context.contentResolver,
                context.getString(R.string.clipboard_label),
                uri,
            )
            clipboard.setPrimaryClip(clipData)
        }

        CopiedSnip(
            uri = uri,
            pixelSize = IntSize(cropWidth, cropHeight),
        )
    }

    private fun pruneOldSnips(snipsDir: File) {
        val files = snipsDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("png", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?: return

        files.drop(MAX_CACHED_SNIPS).forEach { oldFile ->
            oldFile.delete()
        }
    }
}
