package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.capture.QuickSnipAccessibilityService
import com.example.capture.ScreenCaptureService
import com.example.ui.SnipOverlayHost
import com.example.ui.SnipUiState
import com.example.ui.SnipViewModel
import com.example.ui.theme.QuickSnipTheme

class MainActivity : ComponentActivity() {

    private val viewModel: SnipViewModel by viewModels()

    private var awaitingSettingsReturn = false

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val (width, height, densityDpi) = resolveFullDisplayMetrics()
            ScreenCaptureService.startCapture(
                context = this,
                resultCode = result.resultCode,
                resultData = data,
                width = width,
                height = height,
                densityDpi = densityDpi,
            )
        } else {
            viewModel.onConsentCancelled()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureTransparentEdgeToEdgeWindow()

        if (savedInstanceState == null) {
            startBestCapturePath(fromTile = intent.getBooleanExtra(EXTRA_LAUNCHED_FROM_TILE, false))
        }

        setContent {
            QuickSnipTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(uiState) {
                    when (uiState) {
                        is SnipUiState.Selecting -> setSystemBarsVisible(visible = false)

                        SnipUiState.NeedsAccessibilitySetup,
                        SnipUiState.AwaitingConsent,
                        SnipUiState.Capturing,
                        is SnipUiState.ToastFallback,
                        is SnipUiState.PermissionCancelled,
                        -> setSystemBarsVisible(visible = true)

                        SnipUiState.Finished -> finishSilently()
                    }
                }

                SnipOverlayHost(
                    uiState = uiState,
                    onRegionSelected = { rect, canvasSize ->
                        viewModel.commitRegionSelection(this@MainActivity, rect, canvasSize)
                    },
                    onFullScreenSelected = {
                        viewModel.commitFullScreen(this@MainActivity)
                    },
                    onOpenAccessibilitySettings = {
                        openAccessibilitySettings()
                    },
                    onFallbackPopupCapture = {
                        requestScreenCaptureConsent()
                    },
                    onShareSnip = {
                        viewModel.shareFromFallbackToast(this@MainActivity)
                    },
                    onDismissToast = {
                        viewModel.dismissFallbackToast()
                    },
                    onRetryCapture = {
                        startBestCapturePath(fromTile = false)
                    },
                    onCancel = {
                        viewModel.cancelSession()
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        awaitingSettingsReturn = false
        startBestCapturePath(fromTile = intent.getBooleanExtra(EXTRA_LAUNCHED_FROM_TILE, false))
    }

    override fun onResume() {
        super.onResume()
        if (awaitingSettingsReturn) {
            awaitingSettingsReturn = false
            if (QuickSnipAccessibilityService.isConnected) {
                startInstantCapture(fromTile = false)
            }
        }
    }

    private fun startBestCapturePath(fromTile: Boolean) {
        when {
            QuickSnipAccessibilityService.isConnected -> {
                startInstantCapture(fromTile)
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                viewModel.onNeedsAccessibilitySetup()
            }

            else -> {
                requestScreenCaptureConsent()
            }
        }
    }

    private fun startInstantCapture(fromTile: Boolean) {
        viewModel.onStartingInstantCapture()
        val delayMs = if (fromTile) TILE_COLLAPSE_DELAY_MS else LAUNCHER_SETTLE_DELAY_MS
        val started = QuickSnipAccessibilityService.requestScreenshot(delayMs)
        if (!started) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                viewModel.onNeedsAccessibilitySetup()
            } else {
                requestScreenCaptureConsent()
            }
        }
    }

    private fun openAccessibilitySettings() {
        awaitingSettingsReturn = true
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        try {
            startActivity(intent)
        } catch (_: Exception) {
            awaitingSettingsReturn = false
            requestScreenCaptureConsent()
        }
    }

    private fun configureTransparentEdgeToEdgeWindow() {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
            }
        }
    }

    private fun setSystemBarsVisible(visible: Boolean) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun requestScreenCaptureConsent() {
        viewModel.onRequestingConsent()
        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            projectionManager.createScreenCaptureIntent(
                MediaProjectionConfig.createConfigForDefaultDisplay(),
            )
        } else {
            projectionManager.createScreenCaptureIntent()
        }
        mediaProjectionLauncher.launch(captureIntent)
    }

    private fun resolveFullDisplayMetrics(): Triple<Int, Int, Int> {
        val densityDpi = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            Triple(bounds.width(), bounds.height(), densityDpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        }
    }

    private fun finishSilently() {
        finishAndRemoveTask()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val EXTRA_LAUNCHED_FROM_TILE = "extra_launched_from_tile"
        private const val LAUNCHER_SETTLE_DELAY_MS = 80L
        private const val TILE_COLLAPSE_DELAY_MS = 280L
    }
}
