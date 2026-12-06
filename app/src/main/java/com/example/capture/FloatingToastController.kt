package com.example.capture

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.R

/**
 * Renders a lightweight, touch-passthrough bottom floating toast inside
 * [QuickSnipAccessibilityService] using [WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY].
 * Touches outside the pill pass directly to apps underneath while a subtle 5-second edge progress
 * bar counts down before automatic dismissal.
 */
class FloatingToastController(
    private val serviceContext: Context,
) {
    private val windowManager =
        serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var activeView: View? = null
    private var progressAnimator: ValueAnimator? = null
    private var dismissRunnable: Runnable? = null

    fun show(imageUri: Uri, onShareClick: (Uri) -> Unit) {
        mainHandler.post {
            dismissImmediateInternal()

            val pillView = buildToastView(imageUri) { uri ->
                dismissImmediateInternal()
                onShareClick(uri)
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = dp(24)
            }

            try {
                windowManager.addView(pillView, params)
                activeView = pillView

                // Smooth upward entrance
                pillView.alpha = 0f
                pillView.translationY = dp(12).toFloat()
                pillView.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(ENTER_DURATION_MS)
                    .setInterpolator(DecelerateInterpolator())
                    .start()

                // Start 5-second edge progress bar animation
                val progressBar = pillView.findViewWithTag<View>(TAG_PROGRESS_BAR)
                startProgressAnimation(progressBar)

                val runnable = Runnable { dismissAnimatedInternal() }
                dismissRunnable = runnable
                mainHandler.postDelayed(runnable, TOAST_DURATION_MS)
            } catch (_: Exception) {
                activeView = null
            }
        }
    }

    fun dismissImmediate() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dismissImmediateInternal()
        } else {
            mainHandler.post { dismissImmediateInternal() }
        }
    }

    private fun startProgressAnimation(progressBar: View?) {
        progressAnimator?.cancel()
        if (progressBar == null) return

        progressBar.pivotX = 0f
        progressBar.scaleX = 1f

        progressAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = TOAST_DURATION_MS
            interpolator = LinearInterpolator()
            addUpdateListener { animator ->
                progressBar.scaleX = animator.animatedValue as Float
            }
            start()
        }
    }

    private fun dismissAnimatedInternal() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        progressAnimator?.cancel()
        progressAnimator = null

        val view = activeView ?: return
        activeView = null

        view.animate()
            .alpha(0f)
            .translationY(dp(10).toFloat())
            .setDuration(EXIT_DURATION_MS)
            .setListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        removeFromWindowSafely(view)
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        removeFromWindowSafely(view)
                    }
                },
            )
            .start()
    }

    private fun dismissImmediateInternal() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        progressAnimator?.cancel()
        progressAnimator = null

        val view = activeView ?: return
        activeView = null
        view.animate().cancel()
        removeFromWindowSafely(view)
    }

    private fun removeFromWindowSafely(view: View) {
        try {
            if (view.isAttachedToWindow) {
                windowManager.removeViewImmediate(view)
            }
        } catch (_: Exception) {
        }
    }

    private fun buildToastView(
        imageUri: Uri,
        onShare: (Uri) -> Unit,
    ): View {
        val cornerRadiusPx = dp(24).toFloat()
        val typeface = ResourcesCompat.getFont(serviceContext, R.font.space_grotesk)

        val root = FrameLayout(serviceContext).apply {
            elevation = dp(10).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(COLOR_HUD_SURFACE)
                setStroke(dp(1), COLOR_HUD_BORDER)
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
                }
            }
            clipToOutline = true
        }

        val contentRow = LinearLayout(serviceContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(2), dp(6), dp(4))
        }

        val checkIcon = ImageView(serviceContext).apply {
            setImageResource(R.drawable.ic_check_circle)
            contentDescription = null
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                marginEnd = dp(8)
            }
        }

        val messageView = TextView(serviceContext).apply {
            text = serviceContext.getString(R.string.status_copied)
            setTextColor(COLOR_WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface?.let { setTypeface(it) }
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(12)
            }
        }

        val divider = View(serviceContext).apply {
            setBackgroundColor(COLOR_HUD_BORDER)
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(20)).apply {
                marginEnd = dp(4)
            }
        }

        val shareRippleMask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(Color.WHITE)
        }
        val shareButton = LinearLayout(serviceContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(12), dp(0), dp(12), dp(0))
            background = RippleDrawable(
                ColorStateList.valueOf(COLOR_RIPPLE),
                null,
                shareRippleMask,
            )
            contentDescription = serviceContext.getString(R.string.action_share)
            setOnClickListener { onShare(imageUri) }

            val shareIcon = ImageView(serviceContext).apply {
                setImageResource(R.drawable.ic_share)
                contentDescription = null
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                    marginEnd = dp(6)
                }
            }
            val shareText = TextView(serviceContext).apply {
                text = serviceContext.getString(R.string.action_share)
                setTextColor(COLOR_CYAN)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface?.let { setTypeface(it) }
                maxLines = 1
            }
            addView(shareIcon)
            addView(shareText)
        }

        contentRow.addView(checkIcon)
        contentRow.addView(messageView)
        contentRow.addView(divider)
        contentRow.addView(shareButton)

        // Subtle 2dp countdown bar pinned along the bottom inner edge
        val progressTrack = View(serviceContext).apply {
            setBackgroundColor(COLOR_PROGRESS_TRACK)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(2),
                Gravity.BOTTOM,
            )
        }
        val progressBar = View(serviceContext).apply {
            tag = TAG_PROGRESS_BAR
            setBackgroundColor(COLOR_CYAN)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(2),
                Gravity.BOTTOM,
            )
        }

        root.addView(
            contentRow,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        root.addView(progressTrack)
        root.addView(progressBar)

        return root
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            serviceContext.resources.displayMetrics,
        ).toInt()
    }

    companion object {
        const val TOAST_DURATION_MS = 5_000L
        private const val ENTER_DURATION_MS = 180L
        private const val EXIT_DURATION_MS = 160L
        private const val TAG_PROGRESS_BAR = "toast_edge_progress_bar"

        private val COLOR_HUD_SURFACE = Color.parseColor("#DE0B1220")
        private val COLOR_HUD_BORDER = Color.parseColor("#33FFFFFF")
        private val COLOR_WHITE = Color.parseColor("#FFF8FAFC")
        private val COLOR_CYAN = Color.parseColor("#FF38BDF8")
        private val COLOR_PROGRESS_TRACK = Color.parseColor("#2638BDF8")
        private val COLOR_RIPPLE = Color.parseColor("#3338BDF8")
    }
}
