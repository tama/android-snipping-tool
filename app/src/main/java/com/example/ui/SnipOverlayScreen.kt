package com.example.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.SnipCyan
import com.example.ui.theme.SnipEmerald
import com.example.ui.theme.SnipHudBorder
import com.example.ui.theme.SnipHudSurface
import com.example.ui.theme.SnipScrim
import com.example.ui.theme.SnipWhite
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MIN_SELECTION_DP = 14f

@Composable
fun SnipOverlayHost(
    uiState: SnipUiState,
    onRegionSelected: (Rect, IntSize) -> Unit,
    onFullScreenSelected: (IntSize) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onFallbackPopupCapture: () -> Unit,
    onRetryCapture: () -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler {
        onCancel()
    }

    when (uiState) {
        SnipUiState.NeedsAccessibilitySetup -> {
            AccessibilitySetupOverlay(
                onEnableInstantCapture = onOpenAccessibilitySettings,
                onCaptureOnceWithPopup = onFallbackPopupCapture,
                onClose = onCancel,
            )
        }

        SnipUiState.AwaitingConsent,
        SnipUiState.Capturing,
        SnipUiState.Finished,
        -> {
            // Stay completely invisible so the underlying screen is unobstructed for capture.
            Box(modifier = Modifier.fillMaxSize())
        }

        is SnipUiState.Selecting -> {
            SnipSelectionCanvas(
                screenshot = uiState.screenshot,
                copiedRect = null,
                copiedPixelSize = null,
                onRegionSelected = onRegionSelected,
                onFullScreenSelected = onFullScreenSelected,
                onCancel = onCancel,
            )
        }

        is SnipUiState.Copied -> {
            SnipSelectionCanvas(
                screenshot = uiState.screenshot,
                copiedRect = uiState.highlightRect,
                copiedPixelSize = uiState.pixelSize,
                onRegionSelected = { _, _ -> },
                onFullScreenSelected = {},
                onCancel = onCancel,
            )
        }

        is SnipUiState.PermissionCancelled -> {
            PermissionCancelledOverlay(
                reason = uiState.reason,
                onRetry = onRetryCapture,
                onClose = onCancel,
            )
        }
    }
}

@Composable
private fun SnipSelectionCanvas(
    screenshot: Bitmap,
    copiedRect: Rect?,
    copiedPixelSize: IntSize?,
    onRegionSelected: (Rect, IntSize) -> Unit,
    onFullScreenSelected: (IntSize) -> Unit,
    onCancel: () -> Unit,
) {
    val imageBitmap = remember(screenshot) { screenshot.asImageBitmap() }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val minSelectionPx = with(density) { MIN_SELECTION_DP.dp.toPx() }

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragCurrent by remember { mutableStateOf<Offset?>(null) }
    var isDragging by remember { mutableStateOf(false) }

    val activeRect: Rect? = remember(dragStart, dragCurrent, copiedRect, canvasSize) {
        copiedRect ?: run {
            val start = dragStart ?: return@run null
            val current = dragCurrent ?: return@run null
            val maxW = canvasSize.width.toFloat().coerceAtLeast(1f)
            val maxH = canvasSize.height.toFloat().coerceAtLeast(1f)
            Rect(
                left = min(start.x, current.x).coerceIn(0f, maxW),
                top = min(start.y, current.y).coerceIn(0f, maxH),
                right = max(start.x, current.x).coerceIn(0f, maxW),
                bottom = max(start.y, current.y).coerceIn(0f, maxH),
            )
        }
    }

    // Crisp shutter flash animation when copied
    var flashTriggered by remember { mutableStateOf(false) }
    LaunchedEffect(copiedRect) {
        if (copiedRect != null) {
            flashTriggered = true
        }
    }
    val flashAlpha by animateFloatAsState(
        targetValue = if (flashTriggered) 0f else 0.45f,
        animationSpec = tween(durationMillis = 280),
        label = "shutter_flash",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { canvasSize = it }
            .testTag("snip_overlay_canvas"),
    ) {
        // Dedicated full-screen capture + gesture layer underneath the HUD controls
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(copiedRect == null, canvasSize) {
                    if (copiedRect != null) return@pointerInput

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        val startPoint = down.position
                        dragStart = startPoint
                        dragCurrent = startPoint
                        isDragging = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                        var lastPosition = startPoint
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                lastPosition = change.position
                                change.consume()
                                break
                            }
                            lastPosition = change.position
                            dragCurrent = lastPosition
                            change.consume()
                        }

                        isDragging = false
                        val maxW = canvasSize.width.toFloat().coerceAtLeast(1f)
                        val maxH = canvasSize.height.toFloat().coerceAtLeast(1f)
                        val finalRect = Rect(
                            left = min(startPoint.x, lastPosition.x).coerceIn(0f, maxW),
                            top = min(startPoint.y, lastPosition.y).coerceIn(0f, maxH),
                            right = max(startPoint.x, lastPosition.x).coerceIn(0f, maxW),
                            bottom = max(startPoint.y, lastPosition.y).coerceIn(0f, maxH),
                        )

                        if (finalRect.width >= minSelectionPx && finalRect.height >= minSelectionPx) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onRegionSelected(finalRect, canvasSize)
                        } else {
                            // Ignore accidental micro-taps so user can drag cleanly
                            dragStart = null
                            dragCurrent = null
                        }
                    }
                },
        ) {
            // 1:1 frozen full-screen display frame
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )

            // Precision scrim + clear cutout + crosshair & corner brackets
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen),
            ) {
                drawRect(color = SnipScrim)

                val rect = activeRect
                if (rect != null && rect.width > 1f && rect.height > 1f) {
                    // Punch crisp full-brightness hole through scrim
                    drawRect(
                        color = Color.Transparent,
                        topLeft = rect.topLeft,
                        size = rect.size,
                        blendMode = BlendMode.Clear,
                    )

                    // Subtle precision alignment guides extending from active cursor while dragging
                    val pointer = dragCurrent
                    if (isDragging && pointer != null) {
                        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                        val guideColor = Color.White.copy(alpha = 0.24f)
                        drawLine(
                            color = guideColor,
                            start = Offset(0f, pointer.y),
                            end = Offset(size.width, pointer.y),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = dashEffect,
                        )
                        drawLine(
                            color = guideColor,
                            start = Offset(pointer.x, 0f),
                            end = Offset(pointer.x, size.height),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = dashEffect,
                        )
                    }

                    // Shutter flash highlight right upon copy
                    if (copiedRect != null && flashAlpha > 0.01f) {
                        drawRect(
                            color = Color.White.copy(alpha = flashAlpha),
                            topLeft = rect.topLeft,
                            size = rect.size,
                        )
                    }

                    // Crisp high-contrast border + electric cyan corner brackets
                    drawSelectionFrame(
                        rect = rect,
                        accentColor = if (copiedRect != null) SnipEmerald else SnipCyan,
                    )
                }
            }
        }

        // Live pixel dimensions badge anchored cleanly near selection box
        if (activeRect != null && activeRect.width >= minSelectionPx && activeRect.height >= minSelectionPx && copiedRect == null) {
            val scaleX = if (canvasSize.width > 0) screenshot.width.toFloat() / canvasSize.width else 1f
            val scaleY = if (canvasSize.height > 0) screenshot.height.toFloat() / canvasSize.height else 1f
            val pixelW = (activeRect.width * scaleX).roundToInt().coerceAtLeast(1)
            val pixelH = (activeRect.height * scaleY).roundToInt().coerceAtLeast(1)

            val badgeHeightPx = with(density) { 28.dp.roundToPx() }
            val badgeGapPx = with(density) { 8.dp.roundToPx() }
            val horizontalMarginPx = with(density) { 12.dp.roundToPx() }

            val preferredY = activeRect.top.roundToInt() - badgeHeightPx - badgeGapPx
            val badgeY = when {
                preferredY >= horizontalMarginPx -> preferredY
                activeRect.bottom.roundToInt() + badgeGapPx + badgeHeightPx <= canvasSize.height - horizontalMarginPx ->
                    activeRect.bottom.roundToInt() + badgeGapPx
                else -> (activeRect.top.roundToInt() + badgeGapPx).coerceAtLeast(horizontalMarginPx)
            }
            val badgeX = activeRect.left.roundToInt()
                .coerceIn(horizontalMarginPx, (canvasSize.width - 140).coerceAtLeast(horizontalMarginPx))

            Surface(
                color = SnipHudSurface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, SnipHudBorder),
                modifier = Modifier
                    .offset { IntOffset(badgeX, badgeY) }
                    .testTag("selection_dimensions_badge"),
            ) {
                Text(
                    text = stringResource(R.string.hud_selection_dimensions, pixelW, pixelH),
                    style = MaterialTheme.typography.labelMedium,
                    color = SnipWhite,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        // Minimalist floating top HUD pill (hides immediately while dragging so view stays unobstructed)
        AnimatedVisibility(
            visible = !isDragging && copiedRect == null,
            enter = fadeIn(animationSpec = tween(140)),
            exit = fadeOut(animationSpec = tween(90)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 12.dp, start = 16.dp, end = 16.dp),
        ) {
            SnipTopHudBar(
                onFullScreenClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onFullScreenSelected(canvasSize)
                },
                onCancelClick = onCancel,
            )
        }

        // Instant "Copied to clipboard" confirmation pill
        AnimatedVisibility(
            visible = copiedPixelSize != null,
            enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.92f, animationSpec = tween(150)),
            exit = fadeOut(tween(150)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 16.dp),
        ) {
            copiedPixelSize?.let { size ->
                Surface(
                    color = SnipHudSurface,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, SnipEmerald.copy(alpha = 0.65f)),
                    shadowElevation = 8.dp,
                    modifier = Modifier.testTag("copied_confirmation_pill"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = SnipEmerald,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.status_copied),
                            style = MaterialTheme.typography.labelLarge,
                            color = SnipWhite,
                        )
                        Text(
                            text = stringResource(R.string.hud_selection_dimensions, size.width, size.height),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SnipTopHudBar(
    onFullScreenClick: () -> Unit,
    onCancelClick: () -> Unit,
) {
    Surface(
        color = SnipHudSurface,
        shape = CircleShape,
        border = BorderStroke(1.dp, SnipHudBorder),
        shadowElevation = 10.dp,
        modifier = Modifier.testTag("snip_top_hud"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CropFree,
                contentDescription = null,
                tint = SnipCyan,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.hud_drag_hint),
                style = MaterialTheme.typography.labelLarge,
                color = SnipWhite,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(20.dp)
                    .background(SnipHudBorder),
            )
            Spacer(modifier = Modifier.width(4.dp))
            IconButton(
                onClick = onFullScreenClick,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("fullscreen_snip_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Fullscreen,
                    contentDescription = stringResource(R.string.hud_full_screen_desc),
                    tint = SnipWhite,
                    modifier = Modifier.size(22.dp),
                )
            }
            IconButton(
                onClick = onCancelClick,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("cancel_snip_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.hud_cancel_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun AccessibilitySetupOverlay(
    onEnableInstantCapture: () -> Unit,
    onCaptureOnceWithPopup: () -> Unit,
    onClose: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(SnipScrim)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose,
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
    ) {
        Surface(
            color = SnipHudSurface,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, SnipHudBorder),
            shadowElevation = 12.dp,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .testTag("accessibility_setup_card"),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = SnipCyan,
                    modifier = Modifier.size(30.dp),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.setup_card_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = SnipWhite,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.setup_card_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onEnableInstantCapture,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SnipCyan,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("enable_instant_capture_button"),
                ) {
                    Text(
                        text = stringResource(R.string.action_enable_instant),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onCaptureOnceWithPopup,
                    border = BorderStroke(1.dp, SnipHudBorder),
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("capture_once_popup_button"),
                ) {
                    Text(
                        text = stringResource(R.string.action_capture_once_popup),
                        style = MaterialTheme.typography.labelLarge,
                        color = SnipWhite,
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(
                    onClick = onClose,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("close_setup_button"),
                ) {
                    Text(
                        text = stringResource(R.string.action_close),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionCancelledOverlay(
    reason: String?,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(SnipScrim)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose,
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
    ) {
        Surface(
            color = SnipHudSurface,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, SnipHudBorder),
            shadowElevation = 12.dp,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .testTag("permission_cancelled_card"),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.CenterFocusWeak,
                    contentDescription = null,
                    tint = SnipCyan,
                    modifier = Modifier.size(28.dp),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = reason ?: stringResource(R.string.permission_denied_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = SnipWhite,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.permission_denied_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("close_app_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_close),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SnipCyan,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        shape = CircleShape,
                        modifier = Modifier.testTag("retry_capture_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_retry),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawSelectionFrame(
    rect: Rect,
    accentColor: Color,
) {
    val borderStrokePx = 1.5.dp.toPx()
    val cornerStrokePx = 2.75.dp.toPx()
    val cornerArmPx = min(16.dp.toPx(), min(rect.width, rect.height) * 0.35f)

    // Subtle dark outer halo for contrast on bright backgrounds
    drawRect(
        color = Color.Black.copy(alpha = 0.42f),
        topLeft = Offset(rect.left - borderStrokePx, rect.top - borderStrokePx),
        size = Size(rect.width + borderStrokePx * 2f, rect.height + borderStrokePx * 2f),
        style = Stroke(width = borderStrokePx),
    )

    // Crisp white inner outline
    drawRect(
        color = Color.White.copy(alpha = 0.92f),
        topLeft = rect.topLeft,
        size = rect.size,
        style = Stroke(width = borderStrokePx),
    )

    if (cornerArmPx < 4f) return

    // Top-left bracket
    drawLine(accentColor, Offset(rect.left, rect.top), Offset(rect.left + cornerArmPx, rect.top), cornerStrokePx, StrokeCap.Square)
    drawLine(accentColor, Offset(rect.left, rect.top), Offset(rect.left, rect.top + cornerArmPx), cornerStrokePx, StrokeCap.Square)

    // Top-right bracket
    drawLine(accentColor, Offset(rect.right, rect.top), Offset(rect.right - cornerArmPx, rect.top), cornerStrokePx, StrokeCap.Square)
    drawLine(accentColor, Offset(rect.right, rect.top), Offset(rect.right, rect.top + cornerArmPx), cornerStrokePx, StrokeCap.Square)

    // Bottom-left bracket
    drawLine(accentColor, Offset(rect.left, rect.bottom), Offset(rect.left + cornerArmPx, rect.bottom), cornerStrokePx, StrokeCap.Square)
    drawLine(accentColor, Offset(rect.left, rect.bottom), Offset(rect.left, rect.bottom - cornerArmPx), cornerStrokePx, StrokeCap.Square)

    // Bottom-right bracket
    drawLine(accentColor, Offset(rect.right, rect.bottom), Offset(rect.right - cornerArmPx, rect.bottom), cornerStrokePx, StrokeCap.Square)
    drawLine(accentColor, Offset(rect.right, rect.bottom), Offset(rect.right, rect.bottom - cornerArmPx), cornerStrokePx, StrokeCap.Square)
}
