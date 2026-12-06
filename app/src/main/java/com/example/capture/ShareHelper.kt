package com.example.capture

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.R

/**
 * Launches Android's native Share Sheet for a FileProvider-backed PNG snip URI,
 * attaching ClipData so modern Android Share Sheets render a crisp preview thumbnail.
 */
object ShareHelper {

    fun shareImage(
        context: Context,
        imageUri: Uri,
        fromService: Boolean = false,
    ) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, imageUri)
            clipData = ClipData.newUri(
                context.contentResolver,
                context.getString(R.string.clipboard_label),
                imageUri,
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val chooser = Intent.createChooser(
            sendIntent,
            context.getString(R.string.share_chooser_title),
        ).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (fromService) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        context.startActivity(chooser)
    }
}
