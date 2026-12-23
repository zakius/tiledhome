package com.zakius.tiledhome

import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityNodeProvider

/** What a screen reader says about one item. [bounds] are within the view. */
class SpokenItem(val label: String, val bounds: RectF, val heading: Boolean = false)

/**
 * Tells screen readers about the items of a [view] that draws them all itself. Android asks for this only while a
 * service such as TalkBack is on. An item is known by its index from 0 to [count].
 */
class SpokenItems(
    private val view: View,
    private val count: () -> Int,
    private val item: (Int) -> SpokenItem,
    private val tap: (x: Float, y: Float) -> Unit,
    private val hold: ((x: Float, y: Float) -> Unit)? = null,
) : AccessibilityNodeProvider() {
    private val manager = view.context.getSystemService(AccessibilityManager::class.java)
    private var focused = View.NO_ID
    private var hovered = View.NO_ID

    /** The part of an item that the view shows; empty if there is none. */
    private fun shown(item: SpokenItem) = RectF(item.bounds).apply {
        val room = RectF(0f, view.paddingTop.toFloat(), view.width.toFloat(), (view.height - view.paddingBottom).toFloat())
        if (!intersect(room)) setEmpty()
    }

    override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
        if (id == HOST_VIEW_ID) {
            @Suppress("DEPRECATION") // Its replacement needs Android 11.
            val info = AccessibilityNodeInfo.obtain(view)
            view.onInitializeAccessibilityNodeInfo(info)
            for (i in 0 until count()) if (!shown(item(i)).isEmpty) info.addChild(view, i)
            return info
        }
        if (id !in 0 until count()) return null
        val item = item(id)
        val part = shown(item)
        @Suppress("DEPRECATION")
        return AccessibilityNodeInfo.obtain(view, id).apply {
            setParent(view)
            packageName = view.context.packageName
            className = if (item.heading) "android.widget.TextView" else "android.widget.Button"
            contentDescription = item.label
            isEnabled = true
            isVisibleToUser = view.isShown && !part.isEmpty
            val corner = IntArray(2).also(view::getLocationOnScreen)
            setBoundsInScreen(Rect().also(part::roundOut).apply { offset(corner[0], corner[1]) })
            isAccessibilityFocused = id == focused
            addAction(if (id == focused) AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS else AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
            if (item.heading) {
                isHeading = true
                return@apply
            }
            isClickable = true
            addAction(AccessibilityAction.ACTION_CLICK)
            if (hold != null) {
                isLongClickable = true
                addAction(AccessibilityAction.ACTION_LONG_CLICK)
            }
        }
    }

    override fun performAction(id: Int, action: Int, arguments: Bundle?): Boolean {
        if (id == HOST_VIEW_ID) return view.performAccessibilityAction(action, arguments)
        if (id !in 0 until count()) return false
        when (action) {
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                if (focused == id) return false
                focused = id
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                if (focused != id) return false
                focused = View.NO_ID
                send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
            }
            AccessibilityNodeInfo.ACTION_CLICK, AccessibilityNodeInfo.ACTION_LONG_CLICK -> {
                val part = shown(item(id))
                if (part.isEmpty) return false
                val long = action == AccessibilityNodeInfo.ACTION_LONG_CLICK
                send(id, if (long) AccessibilityEvent.TYPE_VIEW_LONG_CLICKED else AccessibilityEvent.TYPE_VIEW_CLICKED)
                if (long) hold?.invoke(part.centerX(), part.centerY()) else tap(part.centerX(), part.centerY())
            }
            else -> return false
        }
        return true
    }

    /** With TalkBack on, a finger on the screen arrives as a hovering one: what is under it gets read out. */
    fun hover(event: MotionEvent): Boolean {
        if (!manager.isTouchExplorationEnabled) return false
        val under = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) View.NO_ID else at(event.x, event.y)
        if (under != hovered) {
            val left = hovered
            hovered = under
            if (under != View.NO_ID) send(under, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            if (left != View.NO_ID) send(left, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
        }
        return under != View.NO_ID
    }

    private fun at(x: Float, y: Float) = (0 until count()).find { shown(item(it)).contains(x, y) } ?: View.NO_ID

    /** The items have changed or moved. */
    fun changed() {
        if (!manager.isEnabled) return
        view.parent?.notifySubtreeAccessibilityStateChanged(view, view, AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE)
    }

    private fun send(id: Int, type: Int) {
        if (!manager.isEnabled || id >= count()) return
        @Suppress("DEPRECATION")
        val event = AccessibilityEvent.obtain(type)
        event.packageName = view.context.packageName
        event.className = "android.widget.Button"
        event.contentDescription = item(id).label
        event.setSource(view, id)
        view.parent?.requestSendAccessibilityEvent(view, event)
    }
}
