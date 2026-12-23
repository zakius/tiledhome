package com.zakius.tiledhome

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Editable
import android.text.InputType
import android.text.TextPaint
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** The page with all apps from A to Z. Its bar sits at the bottom, where a thumb reaches it. */
class AppsPage(private val home: HomeActivity) : FrameLayout(home) {
    private val density = resources.displayMetrics.density
    private val barHeight = (52 * density).toInt()

    val list: AppList = AppList(home) { letter.text = it }
    private val letters: Letters = Letters(home, list) { showLetters(false) }
    private val bar = LinearLayout(home)
    private val letter: TextView = button("", R.string.jump_to_letter) { showLetters(letters.visibility != VISIBLE) }
    private val search = EditText(home)

    init {
        setBackgroundColor(0xA6000000.toInt())
        clipToPadding = false
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        letters.visibility = GONE
        letters.setBackgroundColor(0xF2101010.toInt())
        addView(letters, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        search.apply {
            background = null
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0x99FFFFFF.toInt())
            setHint(R.string.search_apps)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            setOnEditorActionListener { _, _, _ -> list.openFirst(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable) {
                    showLetters(false)
                    list.query = s.toString()
                }
            })
        }
        bar.setBackgroundColor(0xF2202020.toInt())
        bar.addView(letter, LinearLayout.LayoutParams(barHeight, barHeight))
        bar.addView(search, LinearLayout.LayoutParams(0, barHeight, 1f))
        val more = button("⋮", R.string.page_options) {
            home.showPageMenu(RectF(width - barHeight.toFloat(), bar.top.toFloat(), width.toFloat(), bar.bottom.toFloat()))
        }
        bar.addView(more, LinearLayout.LayoutParams(barHeight, barHeight))
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    private fun button(label: String, description: Int, onClick: () -> Unit) = TextView(home).apply {
        text = label
        contentDescription = resources.getString(description)
        gravity = Gravity.CENTER
        setTextColor(0xFFFFFFFF.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        val touch = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, touch, true)
        setBackgroundResource(touch.resourceId)
        setOnClickListener { onClick() }
    }

    /** [keyboard] is the height of the open keyboard, or 0. */
    fun setInsets(left: Int, top: Int, right: Int, bottom: Int, keyboard: Int) {
        val below = maxOf(bottom, keyboard)
        bar.setPadding(left, 0, right, below)
        list.setPadding(left, top, right, below + barHeight)
        letters.setPadding(left, top, right, below + barHeight)
    }

    fun show(apps: List<InstalledApp>, layout: Layout, force: Boolean) = list.show(apps, layout, force)

    private fun showLetters(show: Boolean) {
        letters.visibility = if (show) VISIBLE else GONE
        list.importantForAccessibility = if (show) IMPORTANT_FOR_ACCESSIBILITY_NO else IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    /** Clears the search and closes what is open. False if there was nothing to do. */
    fun reset(): Boolean {
        val open = letters.visibility == VISIBLE || search.text.isNotEmpty()
        showLetters(false)
        if (search.text.isNotEmpty()) search.setText("")
        if (search.hasFocus()) {
            search.clearFocus()
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        }
        return open
    }
}

/** The apps themselves, under their letters. A search shows only the matches, best first, without letters. */
class AppList(home: HomeActivity, private val onLetter: (String) -> Unit) : ScrollPage(home) {
    private class Row(val app: InstalledApp?, val letter: String, val top: Float, val height: Float) {
        var icon: Bitmap? = null
        var asked = false
        var title: String? = null
        val bottom get() = top + height
    }

    private val density = resources.displayMetrics.density
    private val rowHeight = 52 * density
    private val letterHeight = 36 * density
    private val iconSize = (40 * density).toInt()
    private val iconLeft = 16 * density
    private val textLeft = 72 * density
    private val iconPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 16 * resources.displayMetrics.scaledDensity
    }
    private val letterPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8AB4F8.toInt()
        textSize = 16 * resources.displayMetrics.scaledDensity
        isFakeBoldText = true
    }
    private val pressPaint = Paint().apply { color = 0x33FFFFFF }

    private var apps = emptyList<InstalledApp>()
    private var hidden = emptySet<AppId>()
    private var shownIcons: Pair<String?, Map<String, String>>? = null
    private var rows = emptyList<Row>()
    private var pressed: Row? = null
    private var topLetter = ""

    var query = ""
        set(value) {
            if (value == field) return
            field = value
            stopScrolling()
            arrange()
            scrollTo(0f)
        }

    val letters get() = apps.filter { it.id !in hidden }.map { it.letter }.distinct()

    override val maxScroll: Float
        get() = ((rows.lastOrNull()?.bottom ?: 0f) - (height - paddingTop - paddingBottom)).coerceAtLeast(0f)

    fun show(apps: List<InstalledApp>, layout: Layout, force: Boolean) {
        val icons = layout.iconPack to layout.appIcons
        if (!force && apps === this.apps && icons == shownIcons && layout.hidden == hidden) return
        this.apps = apps
        hidden = layout.hidden
        shownIcons = icons
        arrange()
    }

    private fun arrange() {
        val filtering = query.isNotBlank()
        val new = mutableListOf<Row>()
        var y = 0f
        var letter = ""
        for (app in Search.filter(apps, query) { it.folded }) {
            if (!filtering && app.id in hidden) continue
            if (!filtering && app.letter != letter) {
                letter = app.letter
                new += Row(null, letter, y, letterHeight)
                y += letterHeight
            }
            new += Row(app, app.letter, y, rowHeight)
            y += rowHeight
        }
        rows = new
        pressed = null
        scrollTo(scroll)
        invalidate()
        spoken.changed()
    }

    override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
        super.setPadding(left, top, right, bottom)
        scrollTo(scroll)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        rows.forEach { it.title = null }
        scrollTo(scroll)
    }

    fun jumpTo(letter: String) {
        stopScrolling()
        scrollTo(rows.find { it.letter == letter }?.top ?: return)
    }

    fun openFirst() {
        rows.firstOrNull { it.app != null }?.let { home.open(it.app!!.id, boundsOf(it)) }
    }

    private fun boundsOf(row: Row): RectF {
        val top = row.top - scroll + paddingTop
        return RectF(paddingLeft.toFloat(), top, (width - paddingRight).toFloat(), top + row.height)
    }

    private fun iconBounds(row: Row): RectF {
        val left = paddingLeft + iconLeft
        val top = row.top - scroll + paddingTop + (row.height - iconSize) / 2
        return RectF(left, top, left + iconSize, top + iconSize)
    }

    /** The index of the row at a height within the list, or where it would be. */
    private fun indexAt(y: Float): Int {
        val found = rows.binarySearch { if (it.bottom <= y) -1 else if (it.top > y) 1 else 0 }
        return if (found < 0) -found - 1 else found
    }

    /** The app at a height on the screen. Rows also reach under the search bar and the status bar, where they don't count. */
    private fun at(y: Float) = if (y < paddingTop || y > height - paddingBottom) null else rows.getOrNull(indexAt(y + scroll - paddingTop))?.takeIf { it.app != null }

    override fun press(x: Float, y: Float) {
        pressed = at(y)
        if (pressed != null) invalidate()
    }

    override fun release() {
        if (pressed == null) return
        pressed = null
        invalidate()
    }

    override fun prepareHold() {
        pressed?.app?.let { home.prepareMenu(it.id) }
    }

    override fun tap(x: Float, y: Float) {
        val row = at(y) ?: return
        home.open(row.app!!.id, boundsOf(row))
    }

    override fun hold(x: Float, y: Float) {
        val row = at(y) ?: return
        home.holdApp(row.app!!.id, iconBounds(row), x, y)
    }

    override val spokenCount get() = rows.size

    override fun spokenItem(index: Int): SpokenItem {
        val row = rows[index]
        return SpokenItem(row.app?.label ?: row.letter, boundsOf(row), heading = row.app == null)
    }

    override fun iconBounds(pkg: String, user: Long): RectF? {
        val row = rows.find { it.app?.id?.pkg == pkg && it.app.id.user == user } ?: return null
        return iconBounds(row).takeIf { it.top >= paddingTop && it.bottom <= height - paddingBottom }
    }

    override fun onDraw(canvas: Canvas) {
        val first = indexAt(scroll)
        val letter = rows.getOrNull(first)?.letter ?: ""
        if (letter != topLetter) {
            topLetter = letter
            // Changing another view has to wait until this frame is drawn.
            post { onLetter(letter) }
        }
        canvas.clipRect(0, paddingTop, width, height - paddingBottom)
        for (i in first until rows.size) {
            val row = rows[i]
            val top = row.top - scroll + paddingTop
            if (top > height - paddingBottom) break
            val middle = top + row.height / 2
            if (row.app == null) {
                canvas.drawText(row.letter, paddingLeft + iconLeft, middle - (letterPaint.ascent() + letterPaint.descent()) / 2, letterPaint)
                continue
            }
            if (row === pressed) canvas.drawRect(0f, top, width.toFloat(), top + row.height, pressPaint)
            val icon = iconFor(row)
            if (icon != null) canvas.drawBitmap(icon, paddingLeft + iconLeft, middle - iconSize / 2, iconPaint)
            val title = row.title ?: TextUtils.ellipsize(
                row.app.label, namePaint, width - paddingLeft - paddingRight - textLeft - iconLeft, TextUtils.TruncateAt.END,
            ).toString().also { row.title = it }
            canvas.drawText(title, paddingLeft + textLeft, middle - (namePaint.ascent() + namePaint.descent()) / 2, namePaint)
        }
    }

    private fun iconFor(row: Row): Bitmap? {
        if (!row.asked) {
            row.asked = true
            row.icon = home.icons.get(row.app!!.id, null, iconSize, now = false) {
                row.icon = it
                invalidate()
            }
        }
        return row.icon
    }
}

/** All letters at once, to jump to one with a single tap. */
class Letters(home: HomeActivity, private val list: AppList, private val onDone: () -> Unit) : View(home) {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 24 * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val columns = 5
    private val rowCount get() = (list.letters.size + columns - 1) / columns

    /** Letters fill the space from the bottom up, near the thumb that opened them. */
    private val cellHeight
        get() = minOf(72 * resources.displayMetrics.density, (height - paddingTop - paddingBottom).toFloat() / rowCount.coerceAtLeast(1))
    private val top get() = height - paddingBottom - rowCount * cellHeight

    private val spoken by lazy(LazyThreadSafetyMode.NONE) { SpokenItems(this, { list.letters.size }, ::spokenItem, ::tap) }

    private fun spokenItem(index: Int): SpokenItem {
        val cellWidth = width.toFloat() / columns
        val left = cellWidth * (index % columns)
        val above = top + cellHeight * (index / columns)
        return SpokenItem(list.letters[index], RectF(left, above, left + cellWidth, above + cellHeight))
    }

    override fun getAccessibilityNodeProvider() = spoken

    override fun dispatchHoverEvent(event: MotionEvent) = spoken.hover(event) || super.dispatchHoverEvent(event)

    override fun onDraw(canvas: Canvas) {
        val cellWidth = width.toFloat() / columns
        list.letters.forEachIndexed { i, letter ->
            val x = cellWidth * (i % columns + 0.5f)
            val y = top + cellHeight * (i / columns + 0.5f)
            canvas.drawText(letter, x, y - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) tap(event.x, event.y)
        return true
    }

    private fun tap(x: Float, y: Float) {
        val column = (x * columns / width).toInt().coerceIn(0, columns - 1)
        val row = Math.floorDiv((y - top).toInt(), cellHeight.toInt())
        if (row >= 0) list.letters.getOrNull(row * columns + column)?.let(list::jumpTo)
        onDone()
    }
}
