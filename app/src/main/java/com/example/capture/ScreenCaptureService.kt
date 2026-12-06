package com.example.capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.R
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Short-lived foreground service (mediaProjection type) that grabs a single full-screen frame
 * and immediately terminates so the status bar casting chip disappears right away.
 */
class ScreenCaptureService : Service() {

    private var handlerThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val captureCompleted = AtomicBoolean(false)

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            if (captureCompleted.compareAndSet(false, true)) {
                CaptureRepository.emitFailed(getString(R.string.status_capture_failed))
                cleanupAndStop()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_CAPTURE) {
            stopSelf()
            return START_NOT_STICKY
        }

        captureCompleted.set(false)
        startCaptureForeground()

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val width = intent.getIntExtra(EXTRA_WIDTH, 0)
        val height = intent.getIntExtra(EXTRA_HEIGHT, 0)
        val densityDpi = intent.getIntExtra(EXTRA_DENSITY_DPI, resources.displayMetrics.densityDpi)

        if (resultCode != Activity.RESULT_OK || resultData == null || width <= 0 || height <= 0) {
            CaptureRepository.emitFailed(getString(R.string.status_capture_failed))
            cleanupAndStop()
            return START_NOT_STICKY
        }

        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            projectionManager.getMediaProjection(resultCode, resultData)
        } catch (_: Exception) {
            null
        }

        if (projection == null) {
            CaptureRepository.emitFailed(getString(R.string.status_capture_failed))
            cleanupAndStop()
            return START_NOT_STICKY
        }

        mediaProjection = projection

        val thread = HandlerThread("QuickSnipCaptureThread").also { it.start() }
        handlerThread = thread
        val handler = Handler(thread.looper)
        captureHandler = handler

        // Android 14+ mandates registering a MediaProjection.Callback before createVirtualDisplay.
        projection.registerCallback(projectionCallback, handler)

        // Small settle delay ensures the system consent dialog animation has completely vanished.
        handler.postDelayed({
            if (!captureCompleted.get()) {
                beginSingleFrameCapture(projection, handler, width, height, densityDpi)
            }
        }, DIALOG_DISMISS_DELAY_MS)

        // Safety timeout so the foreground service can never hang indefinitely.
        handler.postDelayed({
            if (captureCompleted.compareAndSet(false, true)) {
                CaptureRepository.emitFailed(getString(R.string.status_capture_failed))
                cleanupAndStop()
            }
        }, CAPTURE_TIMEOUT_MS)

        return START_NOT_STICKY
    }

    private fun beginSingleFrameCapture(
        projection: MediaProjection,
        handler: Handler,
        width: Int,
        height: Int,
        densityDpi: Int,
    ) {
        try {
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader = reader

            reader.setOnImageAvailableListener({ availableReader ->
                if (!captureCompleted.compareAndSet(false, true)) return@setOnImageAvailableListener

                val image = try {
                    availableReader.acquireLatestImage()
                } catch (_: Exception) {
                    null
                }

                if (image == null) {
                    captureCompleted.set(false)
                    return@setOnImageAvailableListener
                }

                try {
                    val bitmap = imageToBitmap(image, width, height)
                    CaptureRepository.emitCaptured(bitmap)
                } catch (_: Exception) {
                    CaptureRepository.emitFailed(getString(R.string.status_capture_failed))
                } finally {
                    image.close()
                    cleanupAndStop()
                }
            }, handler)

            virtualDisplay = projection.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            )
        } catch (_: Exception) {
            if (captureCompleted.compareAndSet(false, true)) {
                CaptureRepository.emitFailed(getString(R.string.status_capture_failed))
                cleanupAndStop()
            }
        }
    }

    private fun imageToBitmap(image: android.media.Image, width: Int, height: Int): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        buffer.rewind()
        val pixelStride = plane.pixelStride.coerceAtLeast(1)
        val rowStride = plane.rowStride
        val rowPadding = (rowStride - pixelStride * width).coerceAtLeast(0)
        val paddedWidth = width + rowPadding / pixelStride

        val paddedBitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        paddedBitmap.copyPixelsFromBuffer(buffer)

        return if (paddedWidth == width) {
            paddedBitmap
        } else {
            val exactBitmap = Bitmap.createBitmap(paddedBitmap, 0, 0, width, height)
            paddedBitmap.recycle()
            exactBitmap
        }
    }

    private fun startCaptureForeground() {
        ensureNotificationChannel()
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_snip)
            .setContentTitle(getString(R.string.capture_notification_title))
            .setContentText(getString(R.string.capture_notification_text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOngoing(true)
            .build()

        val foregroundServiceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundServiceType)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.capture_notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = getString(R.string.capture_notification_channel_desc)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun cleanupAndStop() {
        captureHandler?.removeCallbacksAndMessages(null)
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        handlerThread?.quitSafely()
        handlerThread = null
        captureHandler = null

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        captureHandler?.removeCallbacksAndMessages(null)
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        handlerThread?.quitSafely()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_CAPTURE = "com.example.capture.ACTION_CAPTURE"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val EXTRA_WIDTH = "extra_width"
        private const val EXTRA_HEIGHT = "extra_height"
        private const val EXTRA_DENSITY_DPI = "extra_density_dpi"

        private const val VIRTUAL_DISPLAY_NAME = "QuickSnipCapture"
        private const val CHANNEL_ID = "quicksnip_capture_channel"
        private const val NOTIFICATION_ID = 1001
        private const val DIALOG_DISMISS_DELAY_MS = 180L
        private const val CAPTURE_TIMEOUT_MS = 4000L

        fun startCapture(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            width: Int,
            height: Int,
            densityDpi: Int,
        ) {
            CaptureRepository.markCapturing()
            val intent = Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_CAPTURE
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                putExtra(EXTRA_WIDTH, width)
                putExtra(EXTRA_HEIGHT, height)
                putExtra(EXTRA_DENSITY_DPI, densityDpi)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
