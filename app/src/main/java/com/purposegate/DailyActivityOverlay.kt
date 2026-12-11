package com.purposegate

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import androidx.core.content.ContextCompat

/** Mirrors the currently unanswered reminder using the service's accessibility window. */
internal class DailyActivityOverlay(private val service: AccessibilityService) {
    private val manager = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val check = Runnable { refresh() }
    private var button: ImageButton? = null
    private var shownId = 0L
    private var position: Pair<Int, Int>? = null

    fun refresh() {
        handler.removeCallbacks(check)
        val pending = PurposeGateStore.pendingActivityReminder(service)
        if (pending == null || pending.automatic ||
            !service.getSystemService(PowerManager::class.java).isInteractive ||
            service.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            clear()
            return
        }
        val now = System.currentTimeMillis()
        val remaining = pending.expiresAt - now
        if (remaining <= 0L) {
            clear()
        } else if (now < pending.shownAfter) {
            clear()
            handler.postDelayed(check, minOf(pending.shownAfter - now, remaining))
        } else {
            if (shownId != pending.id) show(pending.id)
            handler.postDelayed(check, remaining)
        }
    }

    private fun show(id: Long) {
        clear()
        val size = dp(52)
        val view = ImageButton(service).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(service, R.color.ic_launcher_background))
            }
            clipToOutline = true
            setImageDrawable(ContextCompat.getDrawable(service, R.mipmap.ic_launcher_round))
            scaleType = ImageView.ScaleType.FIT_CENTER
            alpha = .8f
            contentDescription = "你现在在做什么？"
            setOnClickListener {
                val pending = PurposeGateStore.pendingActivityReminder(service)
                if (pending?.id == id && pending.expiresAt > System.currentTimeMillis()) runCatching {
                    service.startActivity(DailyActivityReminder.openIntent(service, id))
                }
                refresh()
            }
        }
        val metrics = manager.currentWindowMetrics
        val insetTypes = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(insetTypes)
        val maxX = (metrics.bounds.width() - insets.left - insets.right - size).coerceAtLeast(0)
        val maxY = (metrics.bounds.height() - insets.top - insets.bottom - size).coerceAtLeast(0)
        val params = WindowManager.LayoutParams(size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            setFitInsetsTypes(insetTypes)
            x = (position?.first ?: maxX - dp(12)).coerceIn(0, maxX)
            y = (position?.second ?: maxY / 2 - dp(80)).coerceIn(0, maxY)
        }
        val gestures = GestureDetector(service, object : GestureDetector.SimpleOnGestureListener() {
            private var startX = 0
            private var startY = 0

            override fun onDown(e: MotionEvent): Boolean {
                startX = params.x
                startY = params.y
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean = view.performClick()

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (e1 == null) return false
                params.x = (startX + (e2.rawX - e1.rawX).toInt()).coerceIn(0, maxX)
                params.y = (startY + (e2.rawY - e1.rawY).toInt()).coerceIn(0, maxY)
                position = params.x to params.y
                runCatching { manager.updateViewLayout(view, params) }
                return true
            }
        }).apply { setIsLongpressEnabled(false) }
        view.setOnTouchListener { _, event -> gestures.onTouchEvent(event); true }
        runCatching { manager.addView(view, params) }.onSuccess {
            button = view
            shownId = id
        }
    }

    fun clear() {
        handler.removeCallbacks(check)
        button?.let { runCatching { manager.removeViewImmediate(it) } }
        button = null
        shownId = 0L
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), service.resources.displayMetrics
    ).toInt()
}
