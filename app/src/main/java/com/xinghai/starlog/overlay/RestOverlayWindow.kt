package com.xinghai.starlog.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.ColorFilter
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.xinghai.starlog.domain.RestTimerEngine
import com.xinghai.starlog.domain.WorkoutSession
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Two bounded, non-focusable windows. Outside touches always belong to the underlying app. */
internal class RestOverlayWindow(
    context: Context,
    private val onAction: (Action) -> Unit,
    private val onReturn: () -> Unit,
    private val onFailure: () -> Unit,
) {
    enum class Action { PAUSE, DECREASE, INCREASE, SKIP }

    private val windowContext = context.createWindowContext(
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY),
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null,
    )
    private val manager = windowContext.getSystemService(WindowManager::class.java)
    private val position = context.getSharedPreferences("rest_overlay_position", Context.MODE_PRIVATE)
    private var onRight = position.getBoolean("right", true)
    private var verticalFraction = position.getFloat("vertical", .73f).coerceIn(0f, 1f)
    private var safe = Rect()
    private var orb: Orb? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelTitle: TextView? = null
    private var panelTimer: TextView? = null
    private var increaseButton: TextView? = null
    private var decreaseButton: TextView? = null
    private var session: WorkoutSession? = null
    private var dragging = false
    private var orbGesture: GestureDetector? = null
    private var snap: ValueAnimator? = null
    private val dark: Boolean get() = (windowContext.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private val ink: Int get() = if (dark) Color.rgb(247, 239, 255) else Color.rgb(48, 37, 63)
    private val muted: Int get() = if (dark) Color.rgb(220, 207, 236) else Color.rgb(92, 77, 111)
    private fun dp(value: Int) = (value * windowContext.resources.displayMetrics.density).roundToInt()

    private fun params(width: Int, height: Int) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT // Absolute display coordinates, also in RTL locales.
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private fun bounds(): Rect {
        val metrics = manager.currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val ime = orb?.rootWindowInsets?.getInsets(WindowInsets.Type.ime())
        val margin = dp(8)
        return Rect(
            insets.left + margin, insets.top + margin,
            metrics.bounds.width() - insets.right - margin,
            metrics.bounds.height() - max(insets.bottom, ime?.bottom ?: 0) - margin,
        )
    }

    fun show(current: WorkoutSession) {
        val remaining = RestTimerEngine.remainingMs(current)
        session = current
        val newBounds = bounds()
        if (newBounds != safe) {
            snap?.cancel()
            safe = newBounds
            placeAtEdge()
        }
        if (orb == null) {
            val view = Orb(windowContext)
            val size = dp((76 * windowContext.resources.configuration.fontScale.coerceIn(1f, 1.5f)).roundToInt())
                .coerceAtMost(minOf(safe.width(), safe.height()).coerceAtLeast(1))
            val layout = params(size, size).apply { title = "Super Log 休息计时器" }
            orb = view
            orbParams = layout
            placeAtEdge()
            view.setOnClickListener { dismissPanel(); onReturn() }
            view.setOnLongClickListener { togglePanel(); true }
            attachDrag(view)
            if (!guard { manager.addView(view, layout) }) return
        }
        val paused = current.restPausedAt != null || current.pausedAt != null
        orb?.update(remaining, paused)
        updatePanel(current, remaining)
    }

    private fun placeAtEdge() {
        val layout = orbParams ?: return
        val maxX = (safe.right - layout.width).coerceAtLeast(safe.left)
        val maxY = (safe.bottom - layout.height).coerceAtLeast(safe.top)
        layout.x = if (onRight) maxX else safe.left
        layout.y = safe.top + ((maxY - safe.top) * verticalFraction).roundToInt()
        orb?.takeIf { it.isAttachedToWindow }?.let { view -> guard { manager.updateViewLayout(view, layout) } }
        placePanel()
    }

    private fun attachDrag(view: View) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var longPressed = false
        val slop = ViewConfiguration.get(windowContext).scaledTouchSlop
        val gestures = GestureDetector(windowContext, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onLongPress(event: MotionEvent) {
                if (!dragging && !longPressed && orb === view && view.isAttachedToWindow) {
                    longPressed = true
                    view.performLongClick()
                }
            }
        })
        orbGesture = gestures
        view.setOnTouchListener { _, event ->
            val layout = orbParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snap?.cancel()
                    downX = event.rawX
                    downY = event.rawY
                    startX = layout.x
                    startY = layout.y
                    dragging = false
                    longPressed = false
                    gestures.onTouchEvent(event)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) dragging = true
                    gestures.onTouchEvent(event)
                    if (dragging) {
                        dismissPanel()
                        layout.x = (startX + dx.roundToInt()).coerceIn(safe.left, max(safe.left, safe.right - layout.width))
                        layout.y = (startY + dy.roundToInt()).coerceIn(safe.top, max(safe.top, safe.bottom - layout.height))
                        guard { manager.updateViewLayout(view, layout) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP && !dragging) {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (abs(dx) > slop || abs(dy) > slop) dragging = true
                    }
                    gestures.onTouchEvent(event)
                    if (dragging) snapToEdge()
                    else if (event.actionMasked == MotionEvent.ACTION_UP && !longPressed) view.performClick()
                    dragging = false
                    longPressed = false
                    true
                }
                else -> {
                    gestures.onTouchEvent(event)
                    false
                }
            }
        }
    }

    private fun snapToEdge() {
        val layout = orbParams ?: return
        onRight = layout.x + layout.width / 2 >= safe.centerX()
        verticalFraction = ((layout.y - safe.top).toFloat() / max(1, safe.height() - layout.height)).coerceIn(0f, 1f)
        position.edit().putBoolean("right", onRight).putFloat("vertical", verticalFraction).apply()
        val target = if (onRight) max(safe.left, safe.right - layout.width) else safe.left
        snap = ValueAnimator.ofInt(layout.x, target).apply {
            duration = 180L
            addUpdateListener { animator ->
                layout.x = animator.animatedValue as Int
                orb?.takeIf { it.isAttachedToWindow }?.let { view -> guard { manager.updateViewLayout(view, layout) } }
            }
            start()
        }
    }

    private fun buttonSurface(color: Int, radius: Int = 16): RippleDrawable {
        fun shape(fill: Int) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
        }
        return RippleDrawable(
            ColorStateList.valueOf(Color.argb(36, 155, 119, 203)), shape(color), shape(Color.WHITE),
        )
    }

    private fun togglePanel() {
        if (panel != null) { dismissPanel(); return }
        val current = session ?: return
        val content = LinearLayout(windowContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(10))
        }
        val header = LinearLayout(windowContext).apply { gravity = Gravity.CENTER_VERTICAL }
        panelTitle = TextView(windowContext).apply {
            textSize = 14f
            setTextColor(muted)
            // Wrap naturally under accessibility font scaling; never ellipsize the state.
            setPadding(0, dp(4), dp(4), dp(4))
            header.addView(this, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        header.addView(ImageButton(windowContext).apply {
            setImageDrawable(ControlGlyph("close", muted))
            imageTintList = ColorStateList.valueOf(muted)
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = buttonSurface(Color.TRANSPARENT, 24)
            contentDescription = "收起休息控制"
            setOnClickListener { dismissPanel() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        content.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        panelTimer = TextView(windowContext).apply {
            textSize = 38f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            setTextColor(ink)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
            content.addView(this, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        fun textButton(label: String, color: Int, textColor: Int = ink, click: () -> Unit) = object : TextView(windowContext) {
            override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"
        }.apply {
            text = label
            textSize = 14f
            setTextColor(textColor)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            setPadding(dp(4), dp(8), dp(4), dp(8))
            isClickable = true
            isFocusable = true
            background = buttonSurface(color, 24)
            // Height is WRAP_CONTENT, so large labels can wrap and grow past the 48dp minimum.
            setOnClickListener { click() }
        }
        val actions = LinearLayout(windowContext).apply { gravity = Gravity.CENTER_VERTICAL }
        val pill = if (dark) Color.rgb(61, 71, 83) else Color.rgb(240, 238, 230)
        decreaseButton = textButton("−10 秒", pill) { onAction(Action.DECREASE) }.apply {
            contentDescription = "减少当前和后续休息 10 秒"
            actions.addView(this, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = dp(6) })
        }
        increaseButton = textButton("+10 秒", pill) { onAction(Action.INCREASE) }.apply {
            contentDescription = "增加当前和后续休息 10 秒"
            actions.addView(this, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = dp(6) })
        }
        val finishFill = if (dark) Color.rgb(124, 201, 255) else Color.rgb(54, 168, 255)
        val finishInk = if (dark) Color.rgb(48, 37, 63) else Color.WHITE
        actions.addView(textButton("完成", finishFill, finishInk) { dismissPanel(); onAction(Action.SKIP) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f))
        content.addView(actions, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(View(windowContext).apply {
            setBackgroundColor(if (dark) Color.argb(90, 222, 205, 242) else Color.argb(110, 174, 151, 198))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
        content.addView(textButton("返回训练", Color.TRANSPARENT) { dismissPanel(); onReturn() }.apply {
            setTextColor(muted)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val popup = ScrollView(windowContext).apply {
            addView(content)
            // Self-drawn translucency and a luminous rim; no cross-window blur dependency.
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                if (dark) intArrayOf(0xF23C304C.toInt(), 0xF02D2B42.toInt(), 0xF0294448.toInt())
                else intArrayOf(0xFFFFFFFF.toInt(), 0xFFFAFCFF.toInt(), 0xFFEDF7FF.toInt()),
            ).apply {
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), if (dark) 0x99DDC7FF.toInt() else 0xF5FFFFFF.toInt())
            }
            elevation = dp(10).toFloat()
            clipToOutline = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) dismissPanel()
                false
            }
            accessibilityPaneTitle = "休息计时控制"
        }
        val layout = params(dp(296).coerceAtMost(safe.width().coerceAtLeast(1)), 1).apply {
            flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            title = "Super Log 休息计时控制"
        }
        panel = popup
        panelParams = layout
        updatePanel(current, RestTimerEngine.remainingMs(current))
        if (!guard { manager.addView(popup, layout) }) return
        orb?.setControlsOpen(true)
    }

    private fun updatePanel(current: WorkoutSession, remaining: Long) {
        if (panel == null) return
        val paused = current.restPausedAt != null || current.pausedAt != null
        var textChanged = false
        fun update(view: TextView?, value: String) {
            if (view != null && view.text.toString() != value) {
                view.text = value
                textChanged = true
            }
        }
        update(panelTitle, when {
            current.pausedAt != null -> "训练已暂停"
            remaining <= 0L -> "休息结束"
            paused -> "休息已暂停"
            else -> "组间休息"
        })
        val seconds = (remaining + 999L) / 1000L
        update(panelTimer, "${(seconds / 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}")
        val owner = RestTimerEngine.activeRestExercise(current)
        increaseButton?.isEnabled = owner != null && remaining > 0L && owner.restSeconds < 3600
        decreaseButton?.isEnabled = owner != null && remaining > 0L && owner.restSeconds > 10
        listOf(increaseButton, decreaseButton).forEach { it?.alpha = if (it?.isEnabled == true) 1f else .4f }
        if (textChanged) placePanel()
    }

    private fun placePanel() {
        val layout = panelParams ?: return
        val anchor = orbParams ?: return
        val popup = panel ?: return
        layout.width = dp(296).coerceAtMost(safe.width().coerceAtLeast(1))
        val maxHeight = dp(560).coerceAtMost(safe.height().coerceAtLeast(1))
        // Natural height for the compact default; a bounded scrolling viewport for large text
        // or short screens. All text keeps its system font scale and can grow vertically.
        popup.measure(
            View.MeasureSpec.makeMeasureSpec(layout.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST),
        )
        layout.height = popup.measuredHeight.coerceIn(1, maxHeight)
        layout.x = (if (onRight) anchor.x - layout.width - dp(8) else anchor.x + anchor.width + dp(8))
            .coerceIn(safe.left, max(safe.left, safe.right - layout.width))
        layout.y = anchor.y.coerceIn(safe.top, max(safe.top, safe.bottom - layout.height))
        if (popup.isAttachedToWindow) guard { manager.updateViewLayout(popup, layout) }
    }

    private fun dismissPanel() {
        val old = panel
        panel = null
        panelParams = null
        panelTitle = null
        panelTimer = null
        increaseButton = null
        decreaseButton = null
        remove(old)
        if (old != null) orb?.setControlsOpen(false)
    }

    private fun cancelOrbGesture() {
        val gestures = orbGesture ?: return
        orbGesture = null
        val cancel = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        gestures.onTouchEvent(cancel)
        cancel.recycle()
    }

    fun hide() {
        cancelOrbGesture()
        snap?.cancel()
        snap = null
        dismissPanel()
        val old = orb
        orb = null
        orbParams = null
        remove(old)
        dragging = false
    }

    fun configurationChanged() { hide(); safe = Rect() }

    private fun remove(view: View?) {
        if (view == null) return
        try { manager.removeViewImmediate(view) }
        catch (_: IllegalArgumentException) { /* Already removed by the system. */ }
        catch (_: SecurityException) { /* Overlay permission was revoked. */ }
    }

    private inline fun guard(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (_: SecurityException) {
        hide(); onFailure(); false
    } catch (_: WindowManager.BadTokenException) {
        hide(); onFailure(); false
    } catch (_: WindowManager.InvalidDisplayException) {
        hide(); onFailure(); false
    } catch (_: IllegalArgumentException) {
        hide(); onFailure(); false
    }

    /** Crisp vector controls instead of platform legacy bitmap media icons. */
    private class ControlGlyph(private val kind: String, private val ink: Int = Color.WHITE) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink; strokeWidth = 1.7f; strokeCap = Paint.Cap.ROUND
        }
        override fun draw(canvas: Canvas) {
            val checkpoint = canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
            if (kind == "play") {
                paint.style = Paint.Style.FILL
                canvas.drawPath(Path().apply { moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close() }, paint)
            } else {
                paint.style = Paint.Style.STROKE
                if (kind == "close") {
                    canvas.drawLine(6f, 6f, 18f, 18f, paint); canvas.drawLine(18f, 6f, 6f, 18f, paint)
                } else {
                    canvas.drawLine(9f, 6f, 9f, 18f, paint); canvas.drawLine(15f, 6f, 15f, 18f, paint)
                }
            }
            canvas.restoreToCount(checkpoint)
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
        @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private class Orb(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var seconds = 0L
        private var controlsOpen = false
        private var paused = false
        init { isClickable = true; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }
        override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"

        fun update(remaining: Long, isPaused: Boolean) {
            seconds = (remaining + 999L) / 1000L
            paused = isPaused
            updateContentDescription()
            invalidate()
        }

        fun setControlsOpen(isOpen: Boolean) {
            if (controlsOpen == isOpen) return
            controlsOpen = isOpen
            updateContentDescription()
        }

        private fun updateContentDescription() {
            contentDescription = "休息${if (paused) "已暂停，" else "，"}剩余${seconds}秒，点击返回训练，" +
                "长按${if (controlsOpen) "收起" else "显示"}休息控制，拖动移动"
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val unit = minOf(width, height) / 76f
            canvas.save()
            canvas.translate(width / 2f, height / 2f)
            canvas.scale(unit, unit)
            paint.style = Paint.Style.FILL
            paint.color = 0x5536A8FF
            canvas.drawCircle(0f, 2f, 36f, paint)
            paint.shader = RadialGradient(-12f, -17f, 61f,
                intArrayOf(0xFF9CE0FF.toInt(), 0xFF36A8FF.toInt(), 0xFF1678D4.toInt()),
                floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
            paint.alpha = 255
            canvas.drawCircle(0f, 0f, 34.5f, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f
            paint.color = 0xEBFFFFFF.toInt()
            canvas.drawCircle(0f, 0f, 33.5f, paint)
            paint.style = Paint.Style.FILL
            canvas.save()
            canvas.rotate(-18f, -10f, -23f)
            paint.color = 0x80FFFFFF.toInt()
            canvas.drawOval(-21f, -27f, 1f, -19f, paint)
            canvas.restore()
            paint.color = Color.WHITE
            canvas.drawRoundRect(-6.5f, -15f, -2.5f, -8f, 2f, 2f, paint)
            canvas.drawRoundRect(2.5f, -15f, 6.5f, -8f, 2f, 2f, paint)
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            val text = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
            paint.textSize = 14f
            if (paint.measureText(text) > 48f) paint.textSize *= 48f / paint.measureText(text)
            canvas.drawText(text, 0f, 6f, paint)
            paint.textSize = 9.5f
            canvas.drawText(if (paused) "已暂停" else "休息中", 0f, 18f, paint)
            canvas.restore()
        }
    }
}

/** The preference belongs to the exercise that owns this rest, not the first unfinished one. */
internal fun restOverlayPreferenceText(session: WorkoutSession): String {
    val owner = RestTimerEngine.activeRestExercise(session) ?: return "未找到休息所属动作，请返回训练"
    return "${owner.name}\n下一组完整休息 · ${owner.restSeconds} 秒"
}
