package com.zakius.tiledhome

import android.annotation.SuppressLint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.roundToInt

/** An open folder: its name, which can be edited in place, over its apps. */
class FolderView(private val home: HomeActivity) : FrameLayout(home) {
    private val density = resources.displayMetrics.density
    private val rowHeight = 96 * density
    private val panel: LinearLayout = LinearLayout(home).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(0xF2262626.toInt())
            cornerRadius = 16 * density
        }
        // Between the apps is still the folder.
        isClickable = true
    }
    private val name = EditText(home).apply {
        background = null
        setTextColor(0xFFFFFFFF.toInt())
        setHintTextColor(0x80FFFFFF.toInt())
        setHint(R.string.folder_name)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnEditorActionListener { _, _, _ -> leaveName(); true }
    }
    private val grid: GridPage = object : GridPage(home) {
        override val cellHeight get() = rowHeight

        override fun tap(x: Float, y: Float) {
            val app = tileAt(x, y)?.app ?: return
            home.open(app, onScreen(boundsOf(tileAt(x, y)!!)))
        }

        override fun hold(x: Float, y: Float) {
            val folder = folder ?: return
            val held = tileAt(x, y) ?: return
            val at = onScreen(RectF(x, y, x, y))
            home.holdFolderApp(onPage, folder, held.app!!, onScreen(boundsOf(held)), at.left, at.top)
        }

        /** The rest of the touch goes on over the home screen, so it needs the screen's coordinates. */
        override fun onHeldMove(event: MotionEvent) {
            val at = onScreen(RectF(event.x, event.y, event.x, event.y))
            val moved = MotionEvent.obtain(event)
            moved.setLocation(at.left, at.top)
            home.moveHeld(moved)
            moved.recycle()
        }
    }

    private var onPage = 0
    private var folder: Tile? = null
    private var anchor = RectF()

    val active get() = folder != null

    init {
        visibility = GONE
        panel.addView(name, LinearLayout.LayoutParams.MATCH_PARENT, (52 * density).toInt())
        name.setPadding((20 * density).toInt(), 0, (20 * density).toInt(), 0)
        addView(panel, LayoutParams(0, 0, Gravity.TOP or Gravity.LEFT))
        panel.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun onScreen(bounds: RectF) =
        bounds.apply { offset((panel.left + grid.left).toFloat(), (panel.top + grid.top).toFloat()) }

    fun show(page: Int, folder: Tile, anchor: RectF) {
        onPage = page
        this.folder = folder
        this.anchor = anchor
        name.setText(folder.title)
        visibility = VISIBLE
        fill()
    }

    /** Shows the icons and apps as they are now, if a folder is open. */
    fun refresh() {
        val folder = folder ?: return
        if (home.layout.pages.getOrNull(onPage)?.tiles?.contains(folder) == true) fill() else close()
    }

    private fun fill() {
        val apps = folder?.folder.orEmpty()
        val tiles = apps.mapIndexed { i, app -> Tile(i % COLUMNS, i / COLUMNS, 1, 1, app = app) }
        val rows = Grid.rows(tiles).coerceAtMost(MOST_ROWS)
        // The dimensions decide the size of the cells, so they have to be known before the apps are shown.
        val width = minOf(resources.displayMetrics.widthPixels - (32 * density).toInt(), (380 * density).toInt())
        val height = (52 * density + rows * rowHeight + 8 * density).toInt()
        panel.layoutParams = (panel.layoutParams as LayoutParams).also {
            it.width = width
            it.height = height
        }
        val settings = home.layout.copy(columns = COLUMNS, iconPercent = 74, showTitles = true, tileColor = 0)
        grid.setPadding(0, 0, 0, (8 * density).toInt())
        grid.show(Page(tiles), settings, force = true)
        grid.stopScrolling()
    }

    /** Beside the tile it belongs to, but always whole and clear of the keyboard. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val gap = (16 * density).toInt()
        val x = (anchor.centerX() - panel.measuredWidth / 2).roundToInt()
            .coerceIn(paddingLeft + gap, (r - l - paddingRight - gap - panel.measuredWidth).coerceAtLeast(paddingLeft + gap))
        val y = (anchor.centerY() - panel.measuredHeight / 2).roundToInt()
            .coerceIn(paddingTop + gap, (b - t - paddingBottom - gap - panel.measuredHeight).coerceAtLeast(paddingTop + gap))
        panel.layout(x, y, x + panel.measuredWidth, y + panel.measuredHeight)
    }

    private fun leaveName() {
        name.clearFocus()
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    }

    fun close() {
        val folder = folder ?: return
        this.folder = null
        visibility = GONE
        if (name.hasFocus()) leaveName()
        val title = name.text.toString().trim().ifEmpty { null }
        if (title != folder.title && home.layout.pages.getOrNull(onPage)?.tiles?.contains(folder) == true) {
            home.layout = home.layout.withTile(onPage, folder, folder.copy(title = title))
        }
    }

    @SuppressLint("ClickableViewAccessibility") // The back gesture closes it too.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) close()
        return true
    }

    private companion object {
        const val COLUMNS = 4
        const val MOST_ROWS = 5
    }
}
