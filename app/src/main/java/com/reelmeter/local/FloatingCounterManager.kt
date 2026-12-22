package com.reelmeter.local

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Manages the draggable, real-time floating numeric counter overlay via WindowManager.
 * - Drag anywhere on screen; position persists across sessions in app-private SharedPreferences.
 * - Tap the bubble to expand today's Shorts / Reels breakdown and quick +/- controls.
 * - Automatically pulses subtly whenever today's count increments.
 */
class FloatingCounterManager(
    private val context: Context,
    private val store: CountStore
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null
    private var isExpanded = false
    private var activePlatform: Platform? = null
    private var isShowing = false

    private val bubbleBgColor = 0xFF0F172A.toInt()
    private val bubbleBorderColor = 0xFF334155.toInt()
    private val limitBorderColor = 0xFFF59E0B.toInt()
    private val softLimit = 50

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    fun show(count: DailyCount, platform: Platform?, animateIncrement: Boolean = false) {
        if (!canDrawOverlays()) return
        mainHandler.post {
            activePlatform = platform
            if (!isShowing) {
                attachView()
            }
            updateContent(count, platform, animateIncrement)
        }
    }

    fun updateIfVisible(count: DailyCount, platform: Platform?, animateIncrement: Boolean = false) {
        mainHandler.post {
            if (!isShowing) return@post
            activePlatform = platform
            updateContent(count, platform, animateIncrement)
        }
    }

    fun hide() {
        mainHandler.post {
            snapAnimator?.cancel()
            val view = overlayView ?: return@post
            try {
                if (view.isAttachedToWindow) {
                    windowManager.removeView(view)
                }
            } catch (_: IllegalArgumentException) {
                // Already detached
            }
            overlayView = null
            layoutParams = null
            isShowing = false
            isExpanded = false
        }
    }

    fun onConfigurationChanged() {
        mainHandler.post {
            val view = overlayView ?: return@post
            val params = layoutParams ?: return@post
            val (safeX, safeY) = clampToScreenBounds(params.x, params.y, view)
            params.x = safeX
            params.y = safeY
            safeUpdateLayout(view, params)
            store.saveBubblePosition(safeX, safeY)
        }
    }

    fun resetToDefaultPosition() {
        store.resetBubblePosition()
        mainHandler.post {
            val view = overlayView ?: return@post
            val params = layoutParams ?: return@post
            val (defX, defY) = defaultPosition()
            params.x = defX
            params.y = defY
            safeUpdateLayout(view, params)
        }
    }

    @SuppressLint("InflateParams")
    private fun attachView() {
        val inflater = LayoutInflater.from(context)
        val root = inflater.inflate(R.layout.bubble_overlay, null)
        val saved = store.getBubblePosition()
        val (startX, startY) = if (saved.hasCustomPosition) {
            saved.x to saved.y
        } else {
            defaultPosition()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX
            y = startY
        }

        val bubbleCard = root.findViewById<LinearLayout>(R.id.bubbleContainer)
        bubbleCard.alpha = 0.92f
        bubbleCard.minimumWidth = dp(58)
        bubbleCard.minimumHeight = dp(58)
        applyBubbleBackground(bubbleCard, limitReached = false)

        attachDragAndTapHandler(bubbleCard, root, params)
        wireExpandedControls(root)

        try {
            windowManager.addView(root, params)
            overlayView = root
            layoutParams = params
            isShowing = true

            // Clamp once laid out so the bubble never spawns partially off-screen
            root.post {
                val p = layoutParams ?: return@post
                val v = overlayView ?: return@post
                val (cx, cy) = clampToScreenBounds(p.x, p.y, v)
                if (cx != p.x || cy != p.y) {
                    p.x = cx
                    p.y = cy
                    safeUpdateLayout(v, p)
                }
            }
        } catch (_: Exception) {
            overlayView = null
            layoutParams = null
            isShowing = false
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndTapHandler(
        dragHandle: View,
        root: View,
        params: WindowManager.LayoutParams
    ) {
        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var isDragging = false

        dragHandle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    isDragging = false
                    view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(90).start()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                        if (isExpanded) {
                            isExpanded = false
                            root.findViewById<View>(R.id.expandedPanel).visibility = View.GONE
                        }
                    }
                    if (isDragging) {
                        val (clampedX, clampedY) = clampToScreenBounds(
                            initialX + dx,
                            initialY + dy,
                            root
                        )
                        params.x = clampedX
                        params.y = clampedY
                        safeUpdateLayout(root, params)
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                    if (isDragging) {
                        if (store.isSnapToEdgeEnabled()) {
                            animateSnapToNearestEdge(root, params)
                        } else {
                            store.saveBubblePosition(params.x, params.y)
                        }
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        toggleExpandedPanel(root, params)
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun wireExpandedControls(root: View) {
        val panel = root.findViewById<View>(R.id.expandedPanel)
        root.findViewById<View>(R.id.btnBubblePlus).setOnClickListener {
            val target = activePlatform ?: Platform.SHORTS
            val updated = store.increment(target, 1)
            updateContent(updated, activePlatform, animateIncrement = true)
        }
        root.findViewById<View>(R.id.btnBubbleMinus).setOnClickListener {
            val target = activePlatform ?: Platform.SHORTS
            val updated = store.increment(target, -1)
            updateContent(updated, activePlatform, animateIncrement = false)
        }
        root.findViewById<View>(R.id.btnBubbleClosePanel).setOnClickListener {
            isExpanded = false
            panel.visibility = View.GONE
        }
    }

    private fun toggleExpandedPanel(root: View, params: WindowManager.LayoutParams) {
        val panel = root.findViewById<View>(R.id.expandedPanel)
        isExpanded = !isExpanded
        panel.visibility = if (isExpanded) View.VISIBLE else View.GONE
        if (isExpanded) {
            updateContent(store.getTodayCount(), activePlatform, animateIncrement = false)
            root.post {
                val (cx, cy) = clampToScreenBounds(params.x, params.y, root)
                params.x = cx
                params.y = cy
                safeUpdateLayout(root, params)
            }
        }
    }

    private fun updateContent(
        count: DailyCount,
        platform: Platform?,
        animateIncrement: Boolean
    ) {
        val root = overlayView ?: return
        val bubbleCard = root.findViewById<LinearLayout>(R.id.bubbleContainer)
        val countText = root.findViewById<TextView>(R.id.bubbleCountText)
        val platformText = root.findViewById<TextView>(R.id.bubblePlatformText)

        countText.text = count.total.toString()
        countText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)

        val showLabel = true
        if (showLabel && platform != null) {
            platformText.visibility = View.VISIBLE
            platformText.text = platform.shortLabel
        } else {
            platformText.visibility = View.GONE
        }

        val limitReached = softLimit > 0 && count.total >= softLimit
        applyBubbleBackground(bubbleCard, limitReached)

        root.findViewById<TextView>(R.id.expandedTotal).text = count.total.toString()
        root.findViewById<TextView>(R.id.expandedShorts).text = count.shorts.toString()
        root.findViewById<TextView>(R.id.expandedReels).text = count.reels.toString()

        if (animateIncrement) {
            bubbleCard.animate()
                .scaleX(1.14f)
                .scaleY(1.14f)
                .setDuration(90)
                .withEndAction {
                    bubbleCard.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                }
                .start()
        }
    }

    private fun applyBubbleBackground(view: View, limitReached: Boolean) {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(bubbleBgColor)
            setStroke(
                dp(if (limitReached) 2 else 1),
                if (limitReached) limitBorderColor else bubbleBorderColor
            )
        }
        view.background = bg
    }

    private fun animateSnapToNearestEdge(root: View, params: WindowManager.LayoutParams) {
        val bounds = getUsableScreenSize()
        val viewWidth = root.width.coerceAtLeast(dp(58))
        val margin = dp(10)
        val maxX = (bounds.first - viewWidth - margin).coerceAtLeast(margin)
        val targetX = if (params.x + viewWidth / 2 < bounds.first / 2) margin else maxX

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 180
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                safeUpdateLayout(root, params)
            }
            start()
        }
        store.saveBubblePosition(targetX, params.y)
    }

    private fun clampToScreenBounds(x: Int, y: Int, view: View): Pair<Int, Int> {
        val (screenW, screenH) = getUsableScreenSize()
        val viewW = view.width.takeIf { it > 0 } ?: dp(58)
        val viewH = view.height.takeIf { it > 0 } ?: dp(58)
        val minMargin = dp(8)
        val topSafe = dp(36)
        val bottomSafe = dp(24)

        val maxX = (screenW - viewW - minMargin).coerceAtLeast(minMargin)
        val maxY = (screenH - viewH - bottomSafe).coerceAtLeast(topSafe)
        return x.coerceIn(minMargin, maxX) to y.coerceIn(topSafe, maxY)
    }

    private fun defaultPosition(): Pair<Int, Int> {
        val (screenW, screenH) = getUsableScreenSize()
        val x = (screenW - dp(58) - dp(14)).coerceAtLeast(dp(12))
        val y = (screenH * 0.28f).roundToInt()
        return x to y
    }

    private fun getUsableScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars()
            )
            val width = metrics.bounds.width() - insets.left - insets.right
            val height = metrics.bounds.height() - insets.top - insets.bottom
            width.coerceAtLeast(320) to height.coerceAtLeast(480)
        } else {
            @Suppress("DEPRECATION")
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun safeUpdateLayout(view: View, params: WindowManager.LayoutParams) {
        try {
            if (view.isAttachedToWindow) {
                windowManager.updateViewLayout(view, params)
            }
        } catch (_: IllegalArgumentException) {
            // View was detached concurrently
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).roundToInt()
}
