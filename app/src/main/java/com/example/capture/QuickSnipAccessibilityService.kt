package com.example.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.RequiresApi
import com.example.R
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal, least-privilege AccessibilityService dedicated strictly to zero-popup screenshot
 * capture via [AccessibilityService.takeScreenshot] on Android 11+ (API 30+).
 * Does not inspect window content or listen to accessibility events.
 */
class QuickSnipAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val captureInFlight = AtomicBoolean(false)

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused — QuickSnip never inspects app content or UI events.
    }

    override fun onInterrupt() {
        // No continuous feedback or speech to interrupt.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        clearReference()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        clearReference()
        super.onDestroy()
    }

    private fun clearReference() {
        if (serviceRef?.get() === this) {
            serviceRef = null
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureNow(delayMs: Long) {
        if (!captureInFlight.compareAndSet(false, true)) return

        CaptureRepository.markCapturing()
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.postDelayed({
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val hardwareBuffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            var hardwareBitmap: Bitmap? = null
                            try {
                                hardwareBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                                val softwareBitmap =
                                    hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                                if (softwareBitmap != null) {
                                    CaptureRepository.emitCaptured(softwareBitmap)
                                } else {
                                    CaptureRepository.emitFailed(
                                        getString(R.string.status_capture_failed),
                                    )
                                }
                            } catch (_: Exception) {
                                CaptureRepository.emitFailed(
                                    getString(R.string.status_capture_failed),
                                )
                            } finally {
                                hardwareBitmap?.recycle()
                                hardwareBuffer.close()
                                captureInFlight.set(false)
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            captureInFlight.set(false)
                            val message = when (errorCode) {
                                ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
                                    getString(R.string.status_capture_cooldown)
                                else ->
                                    getString(R.string.status_capture_failed)
                            }
                            CaptureRepository.emitFailed(message)
                        }
                    },
                )
            } catch (_: Exception) {
                captureInFlight.set(false)
                CaptureRepository.emitFailed(getString(R.string.status_capture_failed))
            }
        }, delayMs)
    }

    companion object {
        @Volatile
        private var serviceRef: WeakReference<QuickSnipAccessibilityService>? = null

        val isConnected: Boolean
            get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && serviceRef?.get() != null

        fun requestScreenshot(delayMs: Long): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
            val service = serviceRef?.get() ?: return false
            service.captureNow(delayMs)
            return true
        }
    }
}
