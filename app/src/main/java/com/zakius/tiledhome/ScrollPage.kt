package com.zakius.tiledhome

import android.graphics.RectF
import android.os.Bundle
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.OverScroller
import kotlin.math.abs

/**
 * A view that scrolls up and down and draws its own items, whose parts can be tapped and held. One view for all items
 * keeps a page as cheap as the few drawing calls it makes.
 */
abstract class ScrollPage(protected val home: HomeActivity) : View(home) {
    private val scroller = OverScroller(context)
    private var scrolling = false
    private var holding = false

    var scroll = 0f
        private set

    /** How far down the content can be scrolled. */
    abstract val maxScroll: Float

    /** Shows the item at a point as pressed. */
    protected abstract fun press(x: Float, y: Float)

    /** Ends what [press] started. */
    protected abstract fun release()

    /** The finger has stayed put for a moment, so [hold] may follow. */
    protected abstract fun prepareHold()
    protected abstract fun tap(x: Float, y: Float)
    protected abstract fun hold(x: Float, y: Float)

    fun scrollBy(dy: Float) = scrollTo(scroll + dy)

    fun scrollTo(y: Float) {
        // Before the first layout a page has no size yet, and the home button can already be pressed.
        val new = if (width == 0) 0f else y.coerceIn(0f, maxScroll)
        if (new == scroll) return
        scroll = new
        invalidate()
        spoken.changed()
    }

    fun stopScrolling() = scroller.forceFinished(true)

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        private var caught = false

        override fun onDown(e: MotionEvent): Boolean {
            caught = !scroller.isFinished
            stopScrolling()
            if (!caught) press(e.x, e.y)
            return true
        }

        override fun onShowPress(e: MotionEvent) = prepareHold()

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            // A tap that stops a moving page is not meant for the item under it.
            if (!caught) tap(e.x, e.y)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (scrolling) return
            holding = true
            parent.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            release()
            hold(e.x, e.y)
        }

        override fun onScroll(start: MotionEvent?, e: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!scrolling) {
                // Sideways belongs to the pager.
                if (start != null && abs(e.x - start.x) > abs(e.y - start.y)) return true
                scrolling = true
                parent.requestDisallowInterceptTouchEvent(true)
                release()
            }
            this@ScrollPage.scrollBy(dy)
            return true
        }

        override fun onFling(start: MotionEvent?, e: MotionEvent, vx: Float, vy: Float): Boolean {
            if (!scrolling) return true
            scroller.fling(0, scroll.toInt(), 0, -vy.toInt(), 0, 0, 0, maxScroll.toInt())
            postInvalidateOnAnimation()
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            scrolling = false
            holding = false
        }
        gestures.onTouchEvent(event)
        if (holding) home.moveHeld(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                release()
                holding = false
            }
            MotionEvent.ACTION_POINTER_UP -> if (event.actionIndex == 0) holding = false
        }
        return true
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currY.toFloat())
            postInvalidateOnAnimation()
        }
    }

    // For screen readers

    protected abstract val spokenCount: Int
    protected abstract fun spokenItem(index: Int): SpokenItem

    protected val spoken by lazy(LazyThreadSafetyMode.NONE) {
        SpokenItems(this, { spokenCount }, ::spokenItem, ::tap, ::holdSpoken)
    }

    /** Leaves the app's shortcuts the time to load that they have while a finger rests. */
    private fun holdSpoken(x: Float, y: Float) {
        press(x, y)
        prepareHold()
        postDelayed({
            release()
            hold(x, y)
        }, 300)
    }

    override fun getAccessibilityNodeProvider() = spoken

    override fun dispatchHoverEvent(event: MotionEvent) = spoken.hover(event) || super.dispatchHoverEvent(event)

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = maxScroll > 0
        if (scroll < maxScroll) info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (scroll > 0) info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val step = (height - paddingTop - paddingBottom) * 0.8f
        val before = scroll
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> scrollBy(step)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> scrollBy(-step)
            else -> return super.performAccessibilityAction(action, arguments)
        }
        return scroll != before
    }

    /** Where the icon of an app is on screen, or null when it isn't. */
    abstract fun iconBounds(pkg: String, user: Long): RectF?
}
