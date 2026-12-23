package com.zakius.tiledhome

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Lays its children out side by side and swipes between them. A swipe only moves the finished pages, so they aren't
 * drawn again while it lasts.
 */
class Pager(context: Context) : ViewGroup(context) {
    private val slop = ViewConfiguration.get(context).scaledPagingTouchSlop
    private val minFling = 400 * resources.displayMetrics.density
    private val dot = 3 * resources.displayMetrics.density
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** The page shown, or on its way to be. */
    var current = 0
        private set

    /** Called when [current] changes. */
    var onPage: (Int) -> Unit = {}

    /** The space at the bottom that belongs to the system. Not padding, which would also shrink the pages. */
    var bottomInset = 0

    private var offset = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var dragging = false
    private var velocity: VelocityTracker? = null

    // The spring that brings a page to rest: it takes over the finger's speed.
    private var springStart = 0L
    private var springFrom = 0f
    private var springVelocity = 0f
    private var settling = false

    init {
        setWillNotDraw(false)
        clipChildren = false
    }

    private val target get() = current * width.toFloat()
    val isAtRest get() = !dragging && !settling

    fun go(page: Int, velocity: Float = 0f) {
        val new = page.coerceIn(0, childCount - 1)
        val changed = new != current
        current = new
        springFrom = offset - target
        // Any faster and the page would swing past its place.
        val fastest = STIFFNESS * abs(springFrom)
        springVelocity = velocity.coerceIn(-fastest, fastest) + STIFFNESS * springFrom
        springStart = System.nanoTime()
        settling = springFrom != 0f
        invalidate()
        if (changed) onPage(new)
    }

    fun jump(page: Int) {
        val new = page.coerceIn(0, childCount - 1)
        val changed = new != current
        current = new
        settling = false
        moveTo(target)
        if (changed) onPage(new)
    }

    private fun moveTo(x: Float) {
        offset = x.coerceIn(0f, ((childCount - 1) * width).coerceAtLeast(0).toFloat())
        for (i in 0 until childCount) {
            val left = i * width - offset
            val child = getChildAt(i)
            child.translationX = left
            child.visibility = if (width == 0 || abs(left) < width) VISIBLE else INVISIBLE
        }
        invalidate()
    }

    override fun computeScroll() {
        if (!settling) return
        val t = (System.nanoTime() - springStart) / 1e9f
        val left = (springFrom + springVelocity * t) * exp(-STIFFNESS * t)
        if (abs(left) < 0.5f && t > 0.05f) {
            settling = false
            moveTo(target)
        } else {
            moveTo(target + left)
            postInvalidateOnAnimation()
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastX = event.x
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
                // A finger on a moving page takes hold of it.
                dragging = settling && abs(offset - target) > slop
                if (dragging) settling = false
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(event)
                val dx = abs(event.x - downX)
                if (!dragging && dx > slop && dx > abs(event.y - downY)) {
                    dragging = true
                    settling = false
                    lastX = event.x
                }
            }
        }
        return dragging
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        velocity?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (dragging) {
                moveTo(offset + lastX - event.x)
                lastX = event.x
            }
            // The first finger holds the page; a second one must not make it jump.
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_UP -> if (dragging && event.actionIndex == 0) {
                dragging = false
                val speed = velocity?.run { computeCurrentVelocity(1000); -xVelocity } ?: 0f
                val nearest = (offset / width).roundToInt()
                val page = when {
                    event.actionMasked == MotionEvent.ACTION_CANCEL || abs(speed) < minFling -> nearest
                    speed > 0 -> (offset / width).toInt() + 1
                    else -> ceil(offset / width).toInt() - 1
                }
                go(page, speed)
            }
        }
        return true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        measureChildren(
            MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) getChildAt(i).layout(0, 0, r - l, b - t)
        if (isAtRest) moveTo(target)
    }

    /** Dots that tell where you are, only while the pages move. */
    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (isAtRest || childCount < 2) return
        val step = dot * 5
        var x = (width - step * (childCount - 1)) / 2
        val nearest = (offset / width).roundToInt()
        for (i in 0 until childCount) {
            dotPaint.color = if (i == nearest) 0xFFFFFFFF.toInt() else 0x80FFFFFF.toInt()
            canvas.drawCircle(x, height - bottomInset - dot * 3, dot, dotPaint)
            x += step
        }
    }

    // For screen readers, which can't swipe the way a finger does

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.HorizontalScrollView"
        info.isScrollable = childCount > 1
        if (current < childCount - 1) info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (current > 0) info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val page = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> current + 1
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> current - 1
            else -> return super.performAccessibilityAction(action, arguments)
        }
        if (page !in 0 until childCount) return false
        go(page)
        return true
    }

    private companion object {
        /** Per second: at 24 a page takes about a quarter of a second to come to rest. */
        const val STIFFNESS = 24f
    }
}
