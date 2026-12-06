package com.example.capture

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface CaptureEvent {
    data object Idle : CaptureEvent
    data object Capturing : CaptureEvent
    data class Captured(val bitmap: Bitmap) : CaptureEvent
    data class Failed(val reason: String) : CaptureEvent
}

/**
 * Lightweight in-memory handoff between [ScreenCaptureService] and [com.example.MainActivity].
 * Holds only the active transient screenshot for the current snipping session.
 */
object CaptureRepository {
    private val _events = MutableStateFlow<CaptureEvent>(CaptureEvent.Idle)
    val events: StateFlow<CaptureEvent> = _events.asStateFlow()

    fun markCapturing() {
        _events.value = CaptureEvent.Capturing
    }

    fun emitCaptured(bitmap: Bitmap) {
        _events.value = CaptureEvent.Captured(bitmap)
    }

    fun emitFailed(reason: String) {
        _events.value = CaptureEvent.Failed(reason)
    }

    fun clear() {
        _events.value = CaptureEvent.Idle
    }
}
