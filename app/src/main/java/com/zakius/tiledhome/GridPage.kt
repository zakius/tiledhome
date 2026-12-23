package com.zakius.tiledhome

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderNode
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.roundToInt

/** A page of tiles. */
open class GridPage(home: HomeActivity) : ScrollPage(home) {
    /** A tile with everything needed to draw it. [bounds] are on the page, before scrolling. */
    private class Drawn(val tile: Tile, val bounds: RectF, val icon: RectF, val title: String?, val color: Int, val missing: Boolean) {
        var bitmap: Bitmap? = null
        val widget = Widgets[tile.widget]

        /** What the widget last drew. It is drawn anew only when it is out of date, not for every frame. */
        var picture: RenderNode? = null

        /** The apps shown on a folder. */
        val small = arrayOfNulls<Bitmap>(if (tile.folder == null) 0 else minOf(tile.folder.size, SMALL * tile.w * SMALL * tile.h))
    }

    private val density = resources.displayMetrics.density
    private val margin = 4 * density
    private val gap = 1.5f * density
    private val titleSize = 12 * resources.displayMetrics.scaledDensity
    private val titleHeight = titleSize * 1.4f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = titleSize
        shade(this, titleSize)
    }
    private val widgetPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = 0x80FFFFFF.toInt()
    }

    private var layout: Layout? = null
    var page = Page()
        private set
    private var drawn = emptyList<Drawn>()
    private var pressed: Drawn? = null

    /** A tile left out because it is under the finger instead. */
    var lifted: Tile? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Lets the page scroll past its last tile, to make room for the one being moved. */
    var roomBelow = false

    /** What the columns share: the short side of the screen, so that tiles keep their size when a tablet is turned. */
    protected open val gridWidth get() = minOf(width, height)
    val cellWidth get() = (gridWidth - 2 * margin) / columns
    open val cellHeight get() = cellWidth
    private val columns get() = layout?.columns ?: 1
    private val firstColumn get() = (width - columns * cellWidth) / 2
    private val room get() = (height - paddingTop - paddingBottom).toFloat()

    /** How many whole rows the screen shows. */
    val visibleRows get() = (room / cellHeight + 0.01f).toInt()

    /** The top of the first row. What the rows leave free is shared between the top and the bottom. */
    private val firstRow get() = paddingTop + (room - visibleRows * cellHeight) / 2

    override val maxScroll: Float
        get() {
            val below = Grid.rows(page.tiles) - visibleRows + (if (roomBelow) visibleRows else 0)
            return below.coerceAtLeast(0) * cellHeight
        }

    /** Shows [page] with the settings of [layout]. Does nothing if that is what it shows already, unless [force]. */
    fun show(page: Page, layout: Layout, force: Boolean) {
        val settings = layout.copy(pages = emptyList(), home = 0)
        if (!force && page == this.page && settings == this.layout) return
        this.page = page
        this.layout = settings
        arrange()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = arrange()

    override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
        if (left == paddingLeft && top == paddingTop && right == paddingRight && bottom == paddingBottom) return
        super.setPadding(left, top, right, bottom)
        arrange()
    }

    private fun arrange() {
        val layout = layout ?: return
        if (width == 0) return
        // Row by row, the order in which a screen reader goes through them.
        drawn = page.tiles.sortedWith(compareBy({ it.y }, { it.x })).map { tile ->
            val bounds = cells(tile)
            val color = tile.color ?: layout.tileColor
            val app = home.apps[tile.app]
            val title = if (tile.showTitle ?: layout.showTitles) app?.label ?: tile.title else null
            val room = if (title.isNullOrEmpty()) 0f else titleHeight
            var size = minOf(bounds.width(), bounds.height() - room) * layout.iconPercent / 100
            if (color != 0) size *= 0.75f
            val left = bounds.centerX() - size / 2
            val top = bounds.centerY() - (size + room) / 2
            val icon = RectF(left, top, left + size.roundToInt(), top + size.roundToInt())
            val fitted = title?.let {
                TextUtils.ellipsize(it, titlePaint, bounds.width() - 4 * density, TextUtils.TruncateAt.END).toString()
            }
            // A folder uses all the room there is, since the icons on it are small already.
            if (tile.folder != null) icon.set(bounds.left + 3 * gap, bounds.top + 3 * gap, bounds.right - 3 * gap, bounds.bottom - 3 * gap - room)
            Drawn(tile, bounds, icon, fitted, color, missing = tile.app != null && app == null)
        }
        // Only the page on screen has to have its icons in the first frame.
        val now = parent !is Pager || home.grid(home.pager.current) === this
        for (one in drawn) {
            one.tile.folder?.take(one.small.size)?.forEachIndexed { i, app ->
                one.small[i] = home.icons.get(app, null, smallSize(one), now) {
                    one.small[i] = it
                    invalidate()
                }
            }
            val app = one.tile.app ?: continue
            if (one.missing || one.icon.width() < 1) continue
            one.bitmap = home.icons.get(app, one.tile.icon, one.icon.width().toInt(), now) {
                one.bitmap = it
                invalidate()
            }
        }
        scrollTo(scroll)
        invalidate()
        spoken.changed()
    }

    /** The size of the icons on a folder. */
    private fun smallSize(one: Drawn) =
        (minOf(one.icon.width() / (SMALL * one.tile.w), one.icon.height() / (SMALL * one.tile.h)) * 0.86f).toInt().coerceAtLeast(1)

    private fun drawFolder(canvas: Canvas, one: Drawn) {
        val icon = one.icon
        if (one.color == 0) {
            fill.color = 0x40FFFFFF
            val corner = minOf(icon.width(), icon.height()) / 5 / maxOf(one.tile.w, one.tile.h)
            canvas.drawRoundRect(icon, corner, corner, fill)
        }
        val size = smallSize(one)
        val across = SMALL * one.tile.w
        val stepX = icon.width() / across
        val stepY = icon.height() / (SMALL * one.tile.h)
        one.small.forEachIndexed { i, bitmap ->
            val left = icon.left + stepX * (i % across) + (stepX - size) / 2
            val top = icon.top + stepY * (i / across) + (stepY - size) / 2
            bitmap?.let { canvas.drawBitmap(it, left, top, iconPaint) }
        }
    }

    /** The place of a tile on the page, before scrolling. */
    private fun cells(tile: Tile): RectF {
        val left = firstColumn + tile.x * cellWidth
        val top = firstRow + tile.y * cellHeight
        return RectF(left, top, left + tile.w * cellWidth, top + tile.h * cellHeight)
    }

    /** The place of a tile on the screen. */
    fun boundsOf(tile: Tile) = cells(tile).apply { offset(0f, -scroll) }

    /** The column and row nearest to a tile's top left corner at a point on the screen. */
    fun cellAt(x: Float, y: Float) =
        ((x - firstColumn) / cellWidth).roundToInt() to ((y + scroll - firstRow) / cellHeight).roundToInt()

    private fun at(x: Float, y: Float) = drawn.find { it.bounds.contains(x, y + scroll) }

    fun tileAt(x: Float, y: Float) = at(x, y)?.tile

    override fun press(x: Float, y: Float) {
        pressed = at(x, y)
        if (pressed != null) invalidate()
    }

    override fun release() {
        if (pressed == null) return
        pressed = null
        invalidate()
    }

    override fun prepareHold() {
        pressed?.tile?.app?.let(home::prepareMenu)
    }

    override fun tap(x: Float, y: Float) {
        val tile = at(x, y)?.tile ?: return
        home.open(tile, boundsOf(tile))
    }

    override fun hold(x: Float, y: Float) {
        val tile = at(x, y)?.tile
        if (tile == null) home.showPageMenu(RectF(x, y, x, y)) else home.holdTile(tile, boundsOf(tile), x, y)
    }

    override val spokenCount get() = drawn.size

    override fun spokenItem(index: Int): SpokenItem {
        val one = drawn[index]
        val folder = one.tile.folder
        val label = when {
            one.widget != null -> one.widget.describe(context)
            folder != null -> resources.getString(
                R.string.folder_spoken, one.tile.title ?: folder.mapNotNull { home.apps[it]?.label }.joinToString(),
            )
            else -> home.apps[one.tile.app]?.label ?: resources.getString(R.string.app_missing)
        }
        return SpokenItem(label, boundsOf(one.tile))
    }

    override fun iconBounds(pkg: String, user: Long): RectF? {
        fun isIt(app: AppId) = app.pkg == pkg && app.user == user
        val found = drawn.find { it.tile.app?.let(::isIt) == true || it.tile.folder?.any(::isIt) == true } ?: return null
        val bounds = RectF(found.icon).apply { offset(0f, -scroll) }
        return bounds.takeIf { it.top >= 0 && it.bottom <= height }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.translate(0f, -scroll)
        for (one in drawn) {
            if (one.tile == lifted || one.bounds.bottom < scroll || one.bounds.top > scroll + height) continue
            if (one === pressed) {
                canvas.save()
                canvas.scale(0.94f, 0.94f, one.bounds.centerX(), one.bounds.centerY())
                draw(canvas, one)
                canvas.restore()
            } else {
                draw(canvas, one)
            }
        }
    }

    private fun draw(canvas: Canvas, one: Drawn) {
        val bounds = one.bounds
        if (one.color != 0) {
            fill.color = one.color
            canvas.drawRect(bounds.left + gap, bounds.top + gap, bounds.right - gap, bounds.bottom - gap, fill)
        }
        if (one.widget != null) {
            // Android empties a node that has left the screen.
            val picture = one.picture?.takeIf { it.hasDisplayList() } ?: record(one.widget, bounds).also { one.picture = it }
            canvas.drawRenderNode(picture)
            return
        }
        if (one.missing) {
            val corner = one.icon.width() / 5
            canvas.drawRoundRect(one.icon, corner, corner, outline)
            return
        }
        if (one.tile.folder != null) drawFolder(canvas, one)
        one.bitmap?.let { canvas.drawBitmap(it, one.icon.left, one.icon.top, iconPaint) }
        if (!one.title.isNullOrEmpty()) {
            val baseline = one.icon.bottom + titleSize * 1.1f
            if (one.color == 0) {
                titlePaint.textAlign = Paint.Align.CENTER
                canvas.drawText(one.title, bounds.centerX(), baseline, titlePaint)
            } else {
                titlePaint.textAlign = Paint.Align.LEFT
                canvas.drawText(one.title, bounds.left + 5 * density, bounds.bottom - 6 * density, titlePaint)
            }
        }
    }

    private fun record(widget: Widget, bounds: RectF): RenderNode {
        widgetPaint.reset()
        widgetPaint.isAntiAlias = true
        widgetPaint.color = 0xFFFFFFFF.toInt()
        shade(widgetPaint, titleSize)
        val node = RenderNode(widget.id)
        node.setPosition(bounds.left.toInt(), bounds.top.toInt(), bounds.right.toInt(), bounds.bottom.toInt())
        widget.draw(context, node.beginRecording(), bounds.width(), bounds.height(), cellWidth, widgetPaint)
        node.endRecording()
        return node
    }

    fun redrawWidgets() {
        drawn.forEach { it.picture = null }
        if (drawn.any { it.widget != null }) invalidate()
    }

    companion object {
        /** How many small icons a folder shows per cell, across and down. */
        private const val SMALL = 2

        /** Gives text the shadow that keeps it readable on any wallpaper. */
        fun shade(paint: Paint, size: Float) = paint.setShadowLayer(size / 4, 0f, size / 12, 0xB0000000.toInt())
    }
}
