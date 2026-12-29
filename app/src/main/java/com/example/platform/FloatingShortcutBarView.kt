package com.example.platform

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.toColorInt
import com.example.R
import com.example.core.EngineState
import kotlin.math.abs

internal data class ShortcutBarViews(
    val root: LinearLayout,
    val statusDot: View,
    val playPauseButton: ImageButton,
    val background: GradientDrawable,
)

/**
 * View builder and touch-drag helper extracted from [FloatingShortcutController].
 * Keeps all 4 controls at 48dp minimum touch targets with zero extra permissions.
 */
internal object FloatingShortcutBarView {

    const val BUTTON_SIZE_DP = 48
    const val FALLBACK_BAR_W_DP = 248
    const val INITIAL_X_DP = 12
    const val INITIAL_Y_MIN_DP = 96

    private const val COLOR_BAR_BG = "#EE0D1215"
    const val COLOR_BORDER_IDLE = "#FF2B3A34"
    const val COLOR_BORDER_CHROME_ACTIVE = "#FF34D399"

    @SuppressLint("ClickableViewAccessibility")
    fun build(
        context: Context,
        initialState: EngineState,
        onControlClick: (ShortcutControl) -> Unit,
        onDragBy: (startX: Int, startY: Int, dx: Float, dy: Float, view: View) -> Unit,
        currentOrigin: () -> Pair<Int, Int>?,
    ): ShortcutBarViews {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(context, 24).toFloat()
            setColor(COLOR_BAR_BG.toColorInt())
            setStroke(dpToPx(context, 1), COLOR_BORDER_IDLE.toColorInt())
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            elevation = dpToPx(context, 8).toFloat()
            setPadding(dpToPx(context, 6), dpToPx(context, 2), dpToPx(context, 6), dpToPx(context, 2))
        }

        val dotSize = dpToPx(context, 8)
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(FloatingShortcutController.statusColorArgb(initialState))
            }
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                marginStart = dpToPx(context, 6)
                marginEnd = dpToPx(context, 2)
            }
        }
        container.addView(dot)

        val dragHandle = ImageView(context).apply {
            setImageResource(R.drawable.ic_shortcut_drag)
            contentDescription = context.getString(R.string.shortcut_drag_cd)
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LinearLayout.LayoutParams(dpToPx(context, 32), dpToPx(context, BUTTON_SIZE_DP))
            setOnTouchListener(
                createDragTouchListener(context, currentOrigin) { sx, sy, dx, dy ->
                    onDragBy(sx, sy, dx, dy, container)
                },
            )
        }
        container.addView(dragHandle)

        val playPauseBtn = createButton(context, R.drawable.ic_shortcut_play, R.string.shortcut_action_play_pause_cd) {
            onControlClick(ShortcutControl.PLAY_PAUSE)
        }
        container.addView(playPauseBtn)

        container.addView(
            createButton(context, R.drawable.ic_shortcut_stop, R.string.shortcut_action_stop_cd) {
                onControlClick(ShortcutControl.STOP)
            },
        )
        container.addView(
            createButton(context, R.drawable.ic_shortcut_chrome, R.string.shortcut_action_chrome_cd) {
                onControlClick(ShortcutControl.OPEN_CHROME)
            },
        )
        container.addView(
            createButton(context, R.drawable.ic_shortcut_app, R.string.shortcut_action_app_cd) {
                onControlClick(ShortcutControl.OPEN_APP)
            },
        )

        return ShortcutBarViews(
            root = container,
            statusDot = dot,
            playPauseButton = playPauseBtn,
            background = bg,
        )
    }

    private fun createButton(
        context: Context,
        iconRes: Int,
        contentDescRes: Int,
        onClick: () -> Unit,
    ): ImageButton {
        val touchSize = dpToPx(context, BUTTON_SIZE_DP)
        val pad = dpToPx(context, 12)
        return ImageButton(context).apply {
            setImageResource(iconRes)
            contentDescription = context.getString(contentDescRes)
            setBackgroundColor(Color.TRANSPARENT)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(touchSize, touchSize)
            setOnClickListener { onClick() }
        }
    }

    private fun createDragTouchListener(
        context: Context,
        currentOrigin: () -> Pair<Int, Int>?,
        onDrag: (startX: Int, startY: Int, dx: Float, dy: Float) -> Unit,
    ): View.OnTouchListener {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        return object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var downRawX = 0f
            private var downRawY = 0f
            private var dragging = false

            @SuppressLint("ClickableViewAccessibility")
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val origin = currentOrigin() ?: return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = origin.first
                        startY = origin.second
                        downRawX = event.rawX
                        downRawY = event.rawY
                        dragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            dragging = true
                        }
                        if (dragging) {
                            onDrag(startX, startY, dx, dy)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        dragging = false
                        return true
                    }
                    else -> return false
                }
            }
        }
    }

    fun dpToPx(context: Context, dp: Int): Int =
        (dp * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
}
