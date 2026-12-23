package com.zakius.tiledhome

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

/** One line of a [Menu]. */
class MenuItem(val label: String, val icon: Drawable? = null, val action: () -> Unit)

/**
 * The menu of whatever is held. It is a view inside the home screen, because opening a window of its own takes longer
 * than a frame.
 */
class Menu(private val home: HomeActivity) : FrameLayout(home) {
    private val density = resources.displayMetrics.density
    private val panel = LinearLayout(home).apply { orientation = LinearLayout.VERTICAL }
    private val scroller = ScrollView(home).apply {
        addView(panel)
        elevation = 8 * density
        clipToOutline = true
    }
    private var anchor = RectF()
    private val safe = Rect()

    val active get() = visibility == VISIBLE

    init {
        visibility = GONE
        accessibilityPaneTitle = resources.getString(R.string.menu)
        addView(scroller, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    fun setInsets(left: Int, top: Int, right: Int, bottom: Int) = safe.set(left, top, right, bottom)

    /** Shows [items] beside [anchor], with a row of color swatches below them if [onColor] is given. */
    fun show(anchor: RectF, items: List<MenuItem>, onColor: ((Int) -> Unit)? = null) {
        this.anchor = anchor
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        scroller.background = GradientDrawable().apply {
            setColor(if (dark) 0xFF2B2B2B.toInt() else 0xFFF7F7F7.toInt())
            cornerRadius = 12 * density
        }
        panel.removeAllViews()
        for (item in items) panel.addView(row(item, if (dark) 0xFFFFFFFF.toInt() else 0xFF1C1C1C.toInt()))
        if (onColor != null) {
            panel.addView(swatches(home) { pick { onColor(it) } }.apply {
                val space = (12 * density).toInt()
                setPadding(space, space, space, space)
            })
        }
        scroller.scrollTo(0, 0)
        visibility = VISIBLE
        home.hideWhatIsCovered()
    }

    fun close() {
        visibility = GONE
        panel.removeAllViews()
        home.hideWhatIsCovered()
    }

    private fun row(item: MenuItem, color: Int) = TextView(context).apply {
        text = item.label
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = (44 * density).toInt()
        minWidth = (180 * density).toInt()
        maxWidth = (300 * density).toInt()
        setPadding((16 * density).toInt(), 0, (20 * density).toInt(), 0)
        item.icon?.let {
            val size = (24 * density).toInt()
            it.setBounds(0, 0, size, size)
            setCompoundDrawables(it, null, null, null)
            compoundDrawablePadding = (12 * density).toInt()
        }
        val touch = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, touch, true)
        setBackgroundResource(touch.resourceId)
        setOnClickListener { pick(item.action) }
    }

    private fun pick(action: () -> Unit) {
        close()
        // What was picked may change the tile, or put something else on the screen.
        home.stopResizing()
        action()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val room = height - safe.top - safe.bottom - (16 * density).toInt()
        scroller.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST),
        )
        setMeasuredDimension(width, height)
    }

    /** Below what it belongs to, or above when there is more room, and never over the edge of the screen. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // Leaves the corners of a tile free.
        val gap = (14 * density).toInt()
        val width = scroller.measuredWidth
        val height = scroller.measuredHeight
        val x = (anchor.centerX() - width / 2).roundToInt()
            .coerceIn(safe.left + gap, (r - l - safe.right - gap - width).coerceAtLeast(safe.left + gap))
        val lowest = b - t - safe.bottom - gap - height
        val below = anchor.bottom.roundToInt() + gap
        val above = anchor.top.roundToInt() - gap - height
        val y = when {
            below <= lowest -> below
            above >= safe.top + gap -> above
            else -> lowest.coerceAtLeast(safe.top + gap)
        }
        scroller.layout(x, y, x + width, y + height)
    }

    /** A touch beside the menu closes it. Such a touch may be for the corner of the tile that the menu belongs to. */
    @SuppressLint("ClickableViewAccessibility") // The back gesture closes it too.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) close()
        return !home.canResize
    }

    companion object {
        /** No color, then those of Windows Phone. */
        val colors = listOf(
            0, 0xFF1BA1E2, 0xFF0050EF, 0xFF6A00FF, 0xFFAA00FF, 0xFFD80073, 0xFFE51400, 0xFFFA6800,
            0xFFE3C800, 0xFF60A917, 0xFF008A00, 0xFF00ABA9, 0xFF647687, 0xFF333333, 0x66000000, 0x33FFFFFF,
        ).map { it.toLong().toInt() }

        /** The [colors] in two rows. The first, for no color, is only an outline. */
        fun swatches(home: android.content.Context, onPick: (Int) -> Unit): View {
            val density = home.resources.displayMetrics.density
            val size = (30 * density).toInt()
            val space = (3 * density).toInt()
            val all = LinearLayout(home).apply { orientation = LinearLayout.VERTICAL }
            val names = home.resources.getStringArray(R.array.color_names)
            for (line in colors.chunked(8)) {
                val row = LinearLayout(home)
                for (color in line) {
                    val swatch = View(home).apply {
                        background = GradientDrawable().apply {
                            setColor(color)
                            setStroke(density.toInt(), 0x80888888.toInt())
                        }
                        contentDescription = names[colors.indexOf(color)]
                        setOnClickListener { onPick(color) }
                    }
                    row.addView(swatch, LinearLayout.LayoutParams(size, size).apply { setMargins(space, space, space, space) })
                }
                all.addView(row, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            return all
        }
    }
}
