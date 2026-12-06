package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect as AndroidRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.capture.CaptureEvent
import com.example.capture.CaptureRepository
import com.example.capture.ClipboardHelper
import com.example.capture.CopiedSnip
import com.example.capture.FloatingToastController
import com.example.capture.QuickSnipAccessibilityService
import com.example.capture.ShareHelper
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SnipUiState {
    data object NeedsAccessibilitySetup : SnipUiState
    data object AwaitingConsent : SnipUiState
    data object Capturing : SnipUiState
    data class Selecting(val screenshot: Bitmap) : SnipUiState
    data class ToastFallback(val copiedSnip: CopiedSnip) : SnipUiState
    data class PermissionCancelled(val reason: String? = null) : SnipUiState
    data object Finished : SnipUiState
}

class SnipViewModel : ViewModel() {

    private val _uiState = MutableStateFlow<SnipUiState>(SnipUiState.AwaitingConsent)
    val uiState: StateFlow<SnipUiState> = _uiState.asStateFlow()

    private var copyInProgress = false
    private var toastTimerJob: Job? = null

    init {
        viewModelScope.launch {
            CaptureRepository.events.collect { event ->
                when (event) {
                    CaptureEvent.Idle -> Unit
                    CaptureEvent.Capturing -> {
                        cancelToastTimer()
                        copyInProgress = false
                        _uiState.value = SnipUiState.Capturing
                    }
                    is CaptureEvent.Captured -> {
                        cancelToastTimer()
                        copyInProgress = false
                        _uiState.value = SnipUiState.Selecting(event.bitmap)
                    }
                    is CaptureEvent.Failed -> {
                        cancelToastTimer()
                        copyInProgress = false
                        _uiState.value = SnipUiState.PermissionCancelled(event.reason)
                    }
                }
            }
        }
    }

    fun onNeedsAccessibilitySetup() {
        cancelToastTimer()
        copyInProgress = false
        CaptureRepository.clear()
        _uiState.value = SnipUiState.NeedsAccessibilitySetup
    }

    fun onStartingInstantCapture() {
        cancelToastTimer()
        copyInProgress = false
        _uiState.value = SnipUiState.Capturing
    }

    fun onRequestingConsent() {
        cancelToastTimer()
        copyInProgress = false
        CaptureRepository.clear()
        _uiState.value = SnipUiState.AwaitingConsent
    }

    fun onConsentCancelled() {
        cancelToastTimer()
        CaptureRepository.clear()
        _uiState.value = SnipUiState.PermissionCancelled()
    }

    fun commitRegionSelection(
        context: Context,
        selectionRect: Rect,
        canvasSize: IntSize,
    ) {
        val current = _uiState.value as? SnipUiState.Selecting ?: return
        if (copyInProgress || canvasSize.width <= 0 || canvasSize.height <= 0) return

        val bitmap = current.screenshot
        val scaleX = bitmap.width.toFloat() / canvasSize.width.toFloat()
        val scaleY = bitmap.height.toFloat() / canvasSize.height.toFloat()

        val pixelRect = AndroidRect(
            (selectionRect.left * scaleX).roundToInt(),
            (selectionRect.top * scaleY).roundToInt(),
            (selectionRect.right * scaleX).roundToInt(),
            (selectionRect.bottom * scaleY).roundToInt(),
        )

        performCopy(
            context = context,
            bitmap = bitmap,
            pixelRect = pixelRect,
        )
    }

    fun commitFullScreen(context: Context) {
        val current = _uiState.value as? SnipUiState.Selecting ?: return
        if (copyInProgress) return

        val bitmap = current.screenshot
        val pixelRect = AndroidRect(0, 0, bitmap.width, bitmap.height)

        performCopy(
            context = context,
            bitmap = bitmap,
            pixelRect = pixelRect,
        )
    }

    fun shareFromFallbackToast(context: Context) {
        val current = _uiState.value as? SnipUiState.ToastFallback ?: return
        cancelToastTimer()
        ShareHelper.shareImage(
            context = context,
            imageUri = current.copiedSnip.uri,
            fromService = false,
        )
        CaptureRepository.clear()
        _uiState.value = SnipUiState.Finished
    }

    fun dismissFallbackToast() {
        cancelToastTimer()
        CaptureRepository.clear()
        _uiState.value = SnipUiState.Finished
    }

    private fun performCopy(
        context: Context,
        bitmap: Bitmap,
        pixelRect: AndroidRect,
    ) {
        copyInProgress = true
        val appContext = context.applicationContext
        viewModelScope.launch {
            val result = ClipboardHelper.cropAndCopyToClipboard(
                context = appContext,
                sourceBitmap = bitmap,
                cropRect = pixelRect,
            )
            result.fold(
                onSuccess = { copiedSnip ->
                    CaptureRepository.clear()
                    val shownViaOverlay = QuickSnipAccessibilityService.showCopiedToast(copiedSnip.uri)
                    if (shownViaOverlay) {
                        // Overlay runs in the Accessibility service; close Activity immediately
                        // so background apps are interactive right away.
                        _uiState.value = SnipUiState.Finished
                    } else {
                        _uiState.value = SnipUiState.ToastFallback(copiedSnip)
                        startFallbackAutoDismissTimer()
                    }
                },
                onFailure = { error ->
                    copyInProgress = false
                    CaptureRepository.clear()
                    _uiState.value = SnipUiState.PermissionCancelled(error.localizedMessage)
                },
            )
        }
    }

    private fun startFallbackAutoDismissTimer() {
        cancelToastTimer()
        toastTimerJob = viewModelScope.launch {
            delay(FloatingToastController.TOAST_DURATION_MS)
            CaptureRepository.clear()
            _uiState.value = SnipUiState.Finished
        }
    }

    private fun cancelToastTimer() {
        toastTimerJob?.cancel()
        toastTimerJob = null
    }

    fun cancelSession() {
        cancelToastTimer()
        CaptureRepository.clear()
        _uiState.value = SnipUiState.Finished
    }

    override fun onCleared() {
        cancelToastTimer()
        CaptureRepository.clear()
        super.onCleared()
    }
}
