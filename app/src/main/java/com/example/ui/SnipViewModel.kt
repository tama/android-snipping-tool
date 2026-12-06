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
import kotlin.math.roundToInt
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
    data class Copied(
        val screenshot: Bitmap,
        val highlightRect: Rect,
        val pixelSize: IntSize,
    ) : SnipUiState
    data class PermissionCancelled(val reason: String? = null) : SnipUiState
    data object Finished : SnipUiState
}

class SnipViewModel : ViewModel() {

    private val _uiState = MutableStateFlow<SnipUiState>(SnipUiState.AwaitingConsent)
    val uiState: StateFlow<SnipUiState> = _uiState.asStateFlow()

    private var copyInProgress = false

    init {
        viewModelScope.launch {
            CaptureRepository.events.collect { event ->
                when (event) {
                    CaptureEvent.Idle -> Unit
                    CaptureEvent.Capturing -> {
                        copyInProgress = false
                        _uiState.value = SnipUiState.Capturing
                    }
                    is CaptureEvent.Captured -> {
                        copyInProgress = false
                        _uiState.value = SnipUiState.Selecting(event.bitmap)
                    }
                    is CaptureEvent.Failed -> {
                        copyInProgress = false
                        _uiState.value = SnipUiState.PermissionCancelled(event.reason)
                    }
                }
            }
        }
    }

    fun onNeedsAccessibilitySetup() {
        copyInProgress = false
        CaptureRepository.clear()
        _uiState.value = SnipUiState.NeedsAccessibilitySetup
    }

    fun onStartingInstantCapture() {
        copyInProgress = false
        _uiState.value = SnipUiState.Capturing
    }

    fun onRequestingConsent() {
        copyInProgress = false
        CaptureRepository.clear()
        _uiState.value = SnipUiState.AwaitingConsent
    }

    fun onConsentCancelled() {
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
            highlightRect = selectionRect,
        )
    }

    fun commitFullScreen(context: Context, canvasSize: IntSize) {
        val current = _uiState.value as? SnipUiState.Selecting ?: return
        if (copyInProgress) return

        val bitmap = current.screenshot
        val pixelRect = AndroidRect(0, 0, bitmap.width, bitmap.height)
        val highlightRect = Rect(
            left = 0f,
            top = 0f,
            right = canvasSize.width.toFloat().coerceAtLeast(1f),
            bottom = canvasSize.height.toFloat().coerceAtLeast(1f),
        )

        performCopy(
            context = context,
            bitmap = bitmap,
            pixelRect = pixelRect,
            highlightRect = highlightRect,
        )
    }

    private fun performCopy(
        context: Context,
        bitmap: Bitmap,
        pixelRect: AndroidRect,
        highlightRect: Rect,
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
                onSuccess = { copiedSize ->
                    _uiState.value = SnipUiState.Copied(
                        screenshot = bitmap,
                        highlightRect = highlightRect,
                        pixelSize = copiedSize,
                    )
                    delay(COPIED_CONFIRMATION_DELAY_MS)
                    CaptureRepository.clear()
                    _uiState.value = SnipUiState.Finished
                },
                onFailure = { error ->
                    copyInProgress = false
                    CaptureRepository.clear()
                    _uiState.value = SnipUiState.PermissionCancelled(error.localizedMessage)
                },
            )
        }
    }

    fun cancelSession() {
        CaptureRepository.clear()
        _uiState.value = SnipUiState.Finished
    }

    override fun onCleared() {
        CaptureRepository.clear()
        super.onCleared()
    }

    companion object {
        private const val COPIED_CONFIRMATION_DELAY_MS = 450L
    }
}
