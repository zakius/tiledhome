package com.zakius.tiledhome

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/** Carries a tile from one place to another, over whatever page is showing. */
class Drag(private val home: HomeActivity) : View(home) {
    private val density = resources.displayMetrics.density
    private val edge = 24 * density
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
    }
    private val iconPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 220 }
    private val join = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF }

    private var tile: Tile? = null

    /** Takes the tile out of where it came from. */
    private var take: (Layout) -> Layout = { it }
    private var icon: Bitmap? = null
    private var x = 0f
    private var y = 0f

    /** Where on the tile the finger holds it, as a share of its size. */
    private var gripX = 0.5f
    private var gripY = 0.5f

    /** Added while carrying the tile past the last page; removed again if nothing ends up there. */
    private var newPage: Int? = null

    val active get() = tile != null

    /** Picks up a tile from the current page. [bounds] is where it is on the screen. */
    fun startTile(tile: Tile, bounds: RectF, x: Float, y: Float) {
        val page = home.pager.current
        start(tile, x, y) { it.withoutTile(page, tile) }
        gripX = (x - bounds.left) / bounds.width()
        gripY = (y - bounds.top) / bounds.height()
        home.grid(page)?.lifted = tile
    }

    /** Picks up a new tile for [app]. [take] removes the app from where it came from, once the tile has a place. */
    fun startApp(app: AppId, x: Float, y: Float, take: (Layout) -> Layout = { it }) {
        start(Tile(0, 0, 1, 1, app = app), x, y, take)
        gripX = 0.5f
        gripY = 0.5f
        home.goToNearestGrid()
    }

    private fun start(tile: Tile, x: Float, y: Float, take: (Layout) -> Layout) {
        this.tile = tile
        this.take = take
        this.x = x
        this.y = y
        icon = tile.app?.let { app ->
            home.icons.get(app, tile.icon, (56 * density).toInt(), now = true) { icon = it; invalidate() }
        }
        home.grids().forEach { it.roomBelow = true }
        invalidate()
    }

    fun move(x: Float, y: Float) {
        this.x = x
        this.y = y
        if (x < edge || x > width - edge) {
            if (!turning) {
                turning = true
                postDelayed(turn, 500)
            }
        } else {
            turning = false
            removeCallbacks(turn)
        }
        if (nearEnd() == 0) {
            scrolling = false
            removeCallbacks(scrollAlong)
        } else if (!scrolling) {
            scrolling = true
            postDelayed(scrollAlong, 500)
        }
        invalidate()
    }

    private var turning = false
    private val turn = object : Runnable {
        override fun run() {
            if (!active) return
            val next = home.pager.current + if (x < edge) -1 else 1
            if (next == home.layout.pages.size && newPage == null) {
                newPage = next
                home.layout = home.layout.plusPage(next, Page())
                home.grids().forEach { it.roomBelow = true }
            }
            home.pager.go(next)
            invalidate()
            postDelayed(this, 900)
        }
    }

    private var scrolling = false

    /** Which way to scroll: only from the edges, clear of the first and last row. */
    private fun nearEnd() = when {
        y < edge -> -1
        y > height - edge -> 1
        else -> 0
    }

    private val scrollAlong = object : Runnable {
        override fun run() {
            if (!active) return
            home.grid(home.pager.current)?.scrollBy(nearEnd() * 6 * density)
            invalidate()
            postOnAnimation(this)
        }
    }

    /** What letting go now would do: show [tile] there, leaving [result], or nothing if that is null. */
    private class Target(val tile: Tile, val result: Layout?, val joins: Boolean = false)

    /** Null over the app list. */
    private fun target(): Target? {
        val tile = tile ?: return null
        val page = home.pager.current
        val grid = home.grid(page) ?: return null
        val columns = home.layout.columns
        val taken = take(home.layout)

        val under = grid.tileAt(x, y)
        if (tile.app != null && under != null && under in taken.pages[page].tiles) {
            under.joinedBy(tile.app)?.let { return Target(under, taken.withTile(page, under, it), joins = true) }
        }
        val (column, row) = grid.cellAt(x - gripX * tile.w * grid.cellWidth, y - gripY * tile.h * grid.cellHeight)
        val placed = tile.copy(x = column.coerceIn(0, (columns - tile.w).coerceAtLeast(0)), y = row.coerceAtLeast(0))
        val fits = Grid.fits(taken.pages[page].tiles, placed, columns)
        return Target(placed, if (fits) taken.plusTile(page, placed) else null)
    }

    fun end(drop: Boolean) {
        if (!active) return
        val result = target()?.result
        if (drop && result != null) home.layout = result
        this.tile = null
        icon = null
        turning = false
        scrolling = false
        removeCallbacks(turn)
        removeCallbacks(scrollAlong)
        home.grids().forEach {
            it.lifted = null
            it.roomBelow = false
            it.scrollBy(0f)
        }
        newPage?.let { if (home.layout.pages[it].tiles.isEmpty()) home.layout = home.layout.withoutPage(it) }
        newPage = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val tile = tile ?: return
        val target = target()
        if (target != null) {
            val bounds = home.grid(home.pager.current)!!.boundsOf(target.tile)
            if (target.joins) canvas.drawRoundRect(bounds, 12 * density, 12 * density, join)
            frame.color = if (target.result != null) 0xFFFFFFFF.toInt() else 0xFFFF6B5E.toInt()
            canvas.drawRect(bounds, frame)
        }
        val grid = home.grids().firstOrNull() ?: return
        val width = tile.w * grid.cellWidth
        val height = tile.h * grid.cellHeight
        val left = x - gripX * width
        val top = y - gripY * height
        val icon = icon
        if (icon != null) {
            canvas.drawBitmap(icon, left + (width - icon.width) / 2, top + (height - icon.height) / 2, iconPaint)
        } else {
            frame.color = 0x99FFFFFF.toInt()
            canvas.drawRect(left, top, left + width, top + height, frame)
        }
    }
}

/** Changes the size of a tile, a whole cell at a time, by dragging its corners. A touch anywhere else ends it. */
class Resize(private val home: HomeActivity) : View(home) {
    private val density = resources.displayMetrics.density
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
        color = 0xFFFFFFFF.toInt()
    }
    private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }

    private var page = 0
    private var tile: Tile? = null

    /** The cell corner opposite the one being dragged, which stays put; null while nothing is dragged. */
    private var fixed: Pair<Int, Int>? = null

    val active get() = tile != null

    init {
        visibility = GONE
    }

    fun start(page: Int, tile: Tile) {
        this.page = page
        this.tile = tile
        fixed = null
        visibility = VISIBLE
        invalidate()
    }

    fun end() {
        tile = null
        visibility = GONE
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val tile = tile ?: return false
        val grid = home.grid(page) ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fixed = oppositeCorner(tile, grid.boundsOf(tile), event.x, event.y)
                if (fixed == null) end()
            }
            MotionEvent.ACTION_POINTER_UP -> if (event.actionIndex == 0) fixed = null
            MotionEvent.ACTION_MOVE -> {
                val (x, y) = fixed ?: return true
                val (column, row) = grid.cellAt(event.x, event.y)
                val left = minOf(x, column).coerceAtLeast(0)
                val right = maxOf(x, column).coerceAtMost(home.layout.columns)
                val top = minOf(y, row).coerceAtLeast(0)
                val bottom = maxOf(y, row)
                val new = tile.copy(x = left, y = top, w = right - left, h = bottom - top)
                if (new == tile || new.w == 0 || new.h == 0) return true
                if (Grid.fits(grid.page.tiles - tile, new, home.layout.columns)) {
                    home.layout = home.layout.withTile(page, tile, new)
                    this.tile = new
                    invalidate()
                }
            }
        }
        return true
    }

    private fun oppositeCorner(tile: Tile, bounds: RectF, x: Float, y: Float): Pair<Int, Int>? {
        val atRight = abs(x - bounds.right) < abs(x - bounds.left)
        val atBottom = abs(y - bounds.bottom) < abs(y - bounds.top)
        val reach = 28 * density
        if (abs(x - if (atRight) bounds.right else bounds.left) > reach) return null
        if (abs(y - if (atBottom) bounds.bottom else bounds.top) > reach) return null
        return (if (atRight) tile.x else tile.x + tile.w) to (if (atBottom) tile.y else tile.y + tile.h)
    }

    override fun onDraw(canvas: Canvas) {
        val tile = tile ?: return
        val bounds = home.grid(page)?.boundsOf(tile) ?: return
        canvas.drawRect(bounds, frame)
        for (x in listOf(bounds.left, bounds.right)) {
            for (y in listOf(bounds.top, bounds.bottom)) canvas.drawCircle(x, y, 7 * density, handle)
        }
    }
}
