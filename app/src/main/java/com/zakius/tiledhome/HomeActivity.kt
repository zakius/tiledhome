package com.zakius.tiledhome

import android.app.Activity
import android.app.ActivityOptions
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs
import kotlin.math.hypot

/** The home screen: the pages, and the overlays that arrange them. */
class HomeActivity : Activity() {
    private val app get() = application as App
    val apps get() = app.apps
    val icons get() = app.icons

    lateinit var pager: Pager
        private set
    private lateinit var root: FrameLayout
    private lateinit var drag: Drag
    private lateinit var resize: Resize
    private lateinit var menu: Menu
    private lateinit var folder: FolderView
    private lateinit var notice: TextView

    private var shown: Layout? = null
    private val bars = Rect()
    private var keyboard = 0

    /** Setting it saves it and shows it. */
    var layout: Layout
        get() = app.store.layout
        set(value) {
            app.store.layout = value
            showLayout()
        }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Phones keep their home screen upright; tablets turn it.
        if (resources.configuration.smallestScreenWidthDp < 600) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        pager = Pager(this)
        pager.onPage = { page ->
            if (!layout.pages[page].appList) appsPage()?.reset()
            matchStatusBar()
        }
        drag = Drag(this)
        resize = Resize(this)
        menu = Menu(this)
        folder = FolderView(this)
        notice = TextView(this).apply {
            setBackgroundColor(0xF2303030.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        root = FrameLayout(this)
        root.addView(pager)
        root.addView(folder)
        root.addView(drag)
        root.addView(resize)
        root.addView(notice, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM,
        ))
        root.addView(menu)
        @Suppress("DEPRECATION") // The replacement needs Android 11, and does the same.
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        root.viewTreeObserver.addOnWindowFocusChangeListener { if (it) matchStatusBar() }
        root.setOnApplyWindowInsetsListener { _, insets -> applyInsets(insets) }
        setContentView(root)

        showLayout()
        pager.jump(layout.home)
        apps.onChange = {
            fillNewLayout()
            showLayout(force = true)
        }
        // After the first frame, which shows what was there last time.
        root.post {
            if (isDestroyed) return@post
            // The apps are known by now if only the layout was lost.
            fillNewLayout()
            apps.refresh()
            loader.execute { CrashLog.collect(application) }
        }
    }

    override fun onDestroy() {
        apps.onChange = {}
        worker.shutdown()
        loader.shutdown()
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        // The settings may have changed it.
        if (shown !== layout) showLayout()
        listenForWidgets()
        redrawWidgets()
        root.post(loadWidgets)
    }

    override fun onStop() {
        super.onStop()
        away = true
        stopListening()
        menu.close()
        resize.end()
        folder.close()
        appsPage()?.reset()
    }

    /** The kinds of widgets on the pages. */
    private fun widgets() = layout.pages.flatMap { it.tiles }.mapNotNull { Widgets[it.widget] }.distinct()

    /** Listens to the broadcasts and content changes that the widgets on the pages need, if any. */
    private fun listenForWidgets() {
        stopListening()
        // Android refuses to watch content that the app mayn't read.
        widgets().filter { it.isAllowed(this) }.mapNotNull { it.source }
            .forEach { contentResolver.registerContentObserver(it, true, content) }
        val actions = widgets().flatMap { it.redrawOn }
        if (actions.isEmpty()) return
        registerReceiver(clock, IntentFilter().apply { actions.distinct().forEach(::addAction) })
        listening = true
    }

    private fun stopListening() {
        contentResolver.unregisterContentObserver(content)
        root.removeCallbacks(loadWidgets)
        if (listening) unregisterReceiver(clock)
        listening = false
    }

    private var listening = false
    private val clock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = redrawWidgets()
    }

    private val content = object : ContentObserver(Handler(Looper.getMainLooper())) {
        // A calendar sync reports many changes in a row.
        override fun onChange(selfChange: Boolean) {
            root.removeCallbacks(loadWidgets)
            root.postDelayed(loadWidgets, 300)
        }
    }

    /** Separate from [worker], which a slow calendar would keep from opening the menu. */
    private val loader = Executors.newSingleThreadExecutor()

    private val loadWidgets = Runnable {
        // A change reported before the listening stopped can still arrive after it.
        if (isDestroyed) return@Runnable
        for (widget in widgets()) {
            if (widget.source == null || !widget.isAllowed(this)) continue
            loader.execute { if (widget.load(applicationContext)) runOnUiThread(::redrawWidgets) }
        }
    }

    private fun redrawWidgets() {
        grids().forEach { it.redrawWidgets() }
    }

    /**
     * True from leaving the home screen until it is back in front. Neither the activity's state nor its focus tells that
     * during a swipe home: it starts this activity while the app still shows, and holds the focus on the home screen too.
     */
    private var away = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) away = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val gesture = HomeGesture.from(intent)
        if (gesture != null) {
            val user = getSystemService(UserManager::class.java).getSerialNumberForUser(gesture.user)
            val page = grid(pager.current) ?: appsPage()?.list
            page?.iconBounds(gesture.app.packageName, user)?.let(gesture::answer)
        }
        // Leaving an app shows the page it was opened from. Home on the home screen itself goes to the home page.
        if (!away) goHome()
    }

    private fun goHome() {
        menu.close()
        resize.end()
        folder.close()
        appsPage()?.reset()
        pager.go(layout.home)
        grid(layout.home)?.run {
            stopScrolling()
            scrollTo(0f)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            menu.active || resize.active -> {
                menu.close()
                resize.end()
            }
            folder.active -> folder.close()
            appsPage()?.reset() == true -> Unit
            else -> goHome()
        }
    }

    /** Dark status bar icons on a light wallpaper; the app list is always dark. */
    private fun matchStatusBar() {
        if (Build.VERSION.SDK_INT < 31) return
        val hints = getSystemService(WallpaperManager::class.java).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.colorHints ?: 0
        val dark = hints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0 && !layout.pages[pager.current].appList
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
        window.insetsController?.setSystemBarsAppearance(if (dark) light else 0, light)
    }

    private fun applyInsets(insets: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= 30) {
            val system = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            bars.set(system.left, system.top, system.right, system.bottom)
            keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
        } else {
            @Suppress("DEPRECATION")
            insets.run {
                bars.set(stableInsetLeft, stableInsetTop, stableInsetRight, stableInsetBottom)
                keyboard = if (systemWindowInsetBottom > stableInsetBottom) systemWindowInsetBottom else 0
            }
        }
        passInsets()
        return insets
    }

    private fun passInsets() {
        pager.bottomInset = bars.bottom
        grids().forEach { it.setPadding(bars.left, bars.top, bars.right, bars.bottom) }
        appsPage()?.setInsets(bars.left, bars.top, bars.right, bars.bottom, keyboard)
        menu.setInsets(bars.left, bars.top, bars.right, bars.bottom)
        folder.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard))
        val space = (16 * resources.displayMetrics.density).toInt()
        notice.setPadding(space + bars.left, space, space + bars.right, space + bars.bottom)
    }

    // Pages

    fun grid(page: Int) = pager.getChildAt(page) as? GridPage

    fun grids() = (0 until pager.childCount).mapNotNull { grid(it) }

    private fun appsPage(): AppsPage? = (0 until pager.childCount).firstNotNullOfOrNull { pager.getChildAt(it) as? AppsPage }

    private fun showLayout(force: Boolean = false) {
        val layout = layout
        matchPages(layout.pages.map { it.appList })
        shown = layout
        layout.pages.forEachIndexed { i, page ->
            grid(i)?.show(page, layout, force)
        }
        appsPage()?.show(apps.list, layout, force)
        folder.refresh()
    }

    /**
     * Gives the pager a view for each page. Views that can stay do: removing the one under the finger would end the
     * touch, and this also runs while a tile is being dragged.
     */
    private fun matchPages(wanted: List<Boolean>) {
        val current = (0 until pager.childCount).map { pager.getChildAt(it) is AppsPage }
        if (current == wanted) return
        val shorter = minOf(current.size, wanted.size)
        val before = (0 until shorter).takeWhile { current[it] == wanted[it] }.size
        val after = (0 until shorter - before).takeWhile { current[current.lastIndex - it] == wanted[wanted.lastIndex - it] }.size
        val kept = appsPage()
        pager.removeViews(before, current.size - before - after)
        for (i in before until wanted.size - after) {
            pager.addView(if (wanted[i]) kept ?: AppsPage(this) else GridPage(this), i)
        }
        if (pager.current >= pager.childCount) pager.jump(pager.childCount - 1)
        for (i in wanted.indices) pager.getChildAt(i).accessibilityPaneTitle = getString(R.string.page_spoken, i + 1, wanted.size)
        passInsets()
    }

    /** Shows the page closest to the current one that can take a tile, adding one if there is none. */
    fun goToNearestGrid() {
        if (layout.pages.all { it.appList }) layout = layout.plusPage(0, Page())
        val nearest = layout.pages.indices.filter { !layout.pages[it].appList }.minBy { abs(it - pager.current) }
        pager.go(nearest)
    }

    // Opening

    fun open(tile: Tile, bounds: RectF) {
        if (tile.app != null) return open(tile.app, bounds)
        if (tile.folder != null) return folder.show(pager.current, tile, bounds)
        val widget = Widgets[tile.widget] ?: return
        if (!widget.isAllowed(this)) return askFor(widget.permission!!, ASK_AFTER_TAP)
        openActivity(widget.open(this) ?: return)
    }

    // Permissions of widgets

    private var refusedBefore = false

    private fun askFor(permission: String, request: Int) {
        refusedBefore = shouldShowRequestPermissionRationale(permission)
        requestPermissions(arrayOf(permission), request)
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<String>, results: IntArray) {
        val permission = permissions.firstOrNull() ?: return
        if (results.first() == PackageManager.PERMISSION_GRANTED) {
            listenForWidgets()
            redrawWidgets()
            loadWidgets.run()
        } else if (request == ASK_AFTER_TAP && !refusedBefore && !shouldShowRequestPermissionRationale(permission)) {
            // Android stops asking after two refusals. Then only its settings can allow it.
            openActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    fun open(id: AppId, bounds: RectF) {
        val from = Rect().also(bounds::roundOut)
        val options = ActivityOptions.makeClipRevealAnimation(root, from.left, from.top, from.width(), from.height())
        apps.launch(id, from, options.toBundle())
    }

    private fun openActivity(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        }
    }

    // Holding. The menu opens at once; moving the finger swaps it for dragging.

    private val worker = Executors.newSingleThreadExecutor()
    private var shortcuts: Pair<AppId, Future<List<MenuItem>>>? = null
    private var held: (() -> Unit)? = null
    private var heldX = 0f
    private var heldY = 0f

    /** Fetches the app's shortcuts while the finger rests, so that the menu can open complete. */
    fun prepareMenu(id: AppId) {
        shortcuts = id to worker.submit(Callable {
            apps.shortcuts(id).take(5).map { shortcut ->
                MenuItem((shortcut.longLabel ?: shortcut.shortLabel).toString(), apps.shortcutIcon(shortcut)) {
                    apps.launch(shortcut, Rect())
                }
            }
        })
    }

    private fun shortcutItems(id: AppId): List<MenuItem> {
        val (preparedId, items) = shortcuts ?: return emptyList()
        if (preparedId != id) return emptyList()
        return try {
            items.get(16, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            emptyList()
        } catch (_: ExecutionException) {
            // Android refuses when the profile is locked or another app has become the default home app.
            emptyList()
        }
    }

    fun holdTile(tile: Tile, bounds: RectF, x: Float, y: Float) {
        val page = pager.current
        heldX = x
        heldY = y
        held = {
            resize.end()
            drag.startTile(tile, bounds, heldX, heldY)
        }
        resize.start(page, tile)
        showTileMenu(page, tile, bounds)
    }

    fun holdApp(id: AppId, bounds: RectF, x: Float, y: Float) {
        heldX = x
        heldY = y
        held = {
            appsPage()?.reset()
            drag.startApp(id, heldX, heldY)
        }
        showAppMenu(id, bounds)
    }

    fun holdFolderApp(page: Int, inFolder: Tile, id: AppId, bounds: RectF, x: Float, y: Float) {
        heldX = x
        heldY = y
        // Found by its place, because closing the folder may give it a new name.
        val take = { layout: Layout ->
            val now = layout.pages[page].tiles.find { it.x == inFolder.x && it.y == inFolder.y && it.folder != null }
            if (now == null) layout else layout.withoutFolderApp(page, now, id)
        }
        held = {
            folder.close()
            drag.startApp(id, heldX, heldY, take)
        }
        val items = shortcutItems(id) + listOf(
            item(R.string.take_out) {
                folder.close()
                val taken = take(layout)
                layout = taken.plusTile(page, Grid.place(taken.pages[page].tiles, Tile(0, 0, 1, 1, app = id), taken.columns))
            },
            item(R.string.change_icon) { pickIcon(id, null, null) },
        ) + appItems(id, bounds)
        menu.show(bounds, items)
    }

    /**
     * The rest of the touch that held something, in the screen's coordinates: those of the page it began on are wrong
     * once that page has moved away. The finger that holds is the first one; what others do doesn't matter.
     */
    fun moveHeld(event: MotionEvent) {
        val x = event.rawX
        val y = event.rawY
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val start = held
                if (start != null && hypot(x - heldX, y - heldY) > ViewConfiguration.get(this).scaledTouchSlop) {
                    held = null
                    menu.close()
                    start()
                }
                if (drag.active) drag.move(x, y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_UP -> {
                if (event.actionIndex != 0) return
                held = null
                drag.end(drop = event.actionMasked != MotionEvent.ACTION_CANCEL)
            }
        }
    }

    /** Keeps screen readers out of what is under an open menu or folder. */
    fun hideWhatIsCovered() {
        val hidden = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val shown = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        pager.importantForAccessibility = if (menu.active || folder.active) hidden else shown
        folder.importantForAccessibility = if (menu.active) hidden else shown
    }

    /** Whether a tile shows its corners for resizing. */
    val canResize get() = resize.active

    fun stopResizing() = resize.end()

    // Menus

    private fun item(label: Int, action: () -> Unit) = MenuItem(getString(label), action = action)

    private fun showTileMenu(page: Int, tile: Tile, bounds: RectF) {
        val items = mutableListOf<MenuItem>()
        val id = tile.app
        if (id != null) items += shortcutItems(id)
        if (id != null) items += item(R.string.change_icon) { pickIcon(id, page, tile) }
        if (tile.widget == null) {
            val titled = tile.showTitle ?: layout.showTitles
            items += item(if (titled) R.string.hide_title else R.string.show_title) {
                layout = layout.withTile(page, tile, tile.copy(showTitle = !titled))
            }
        }
        items += item(R.string.background) {
            val follow = item(R.string.follow_settings) { layout = layout.withTile(page, tile, tile.copy(color = null)) }
            menu.show(bounds, listOf(follow)) { layout = layout.withTile(page, tile, tile.copy(color = it)) }
        }
        items += item(R.string.remove) { changeWithUndo(R.string.tile_removed) { it.withoutTile(page, tile) } }
        if (id != null) items += appItems(id, bounds)
        items += item(R.string.home_screen) { showPageMenu(bounds) }
        menu.show(bounds, items)
    }

    private fun showAppMenu(id: AppId, bounds: RectF) {
        val items = shortcutItems(id) + listOf(
            item(R.string.add_to_home) {
                goToNearestGrid()
                val page = pager.current
                layout = layout.plusTile(page, Grid.place(layout.pages[page].tiles, Tile(0, 0, 1, 1, app = id), layout.columns))
            },
            item(R.string.change_icon) { pickIcon(id, null, null) },
            if (id in layout.hidden) {
                item(R.string.unhide) { layout = layout.copy(hidden = layout.hidden - id) }
            } else {
                item(R.string.hide) { changeWithUndo(R.string.app_hidden) { it.copy(hidden = it.hidden + id) } }
            },
        ) + appItems(id, bounds)
        menu.show(bounds, items)
    }

    private fun appItems(id: AppId, bounds: RectF): List<MenuItem> {
        val items = mutableListOf(item(R.string.app_info) { apps.showInfo(id, Rect().also(bounds::roundOut)) })
        // Apps that came with the phone are outside /data.
        if (apps[id]?.stamp?.startsWith("/data/") == true) {
            items += item(R.string.uninstall) {
                openActivity(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", id.pkg, null)).putExtra(Intent.EXTRA_USER, apps.user(id)))
            }
        }
        return items
    }

    fun showPageMenu(anchor: RectF) {
        val page = pager.current
        val items = mutableListOf<MenuItem>()
        if (!layout.pages[page].appList) {
            items += item(R.string.add_widget) {
                menu.show(anchor, Widgets.all.map { widget -> item(widget.title) { addWidget(page, widget) } })
            }
        }
        items += item(R.string.pages) { showPagesMenu(page, anchor) }
        items += item(R.string.wallpaper) {
            openActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), getString(R.string.wallpaper)))
        }
        items += item(R.string.settings) { startActivity(Intent(this, SettingsActivity::class.java)) }
        menu.show(anchor, items)
    }

    private fun addWidget(page: Int, widget: Widget) {
        val tile = Tile(0, 0, widget.w, widget.h, widget = widget.id)
        layout = layout.plusTile(page, Grid.place(layout.pages[page].tiles, tile, layout.columns))
        listenForWidgets()
        if (widget.isAllowed(this)) loadWidgets.run() else askFor(widget.permission!!, ASK)
    }

    private fun showPagesMenu(page: Int, anchor: RectF) {
        val items = mutableListOf<MenuItem>()
        if (page != layout.home) items += item(R.string.make_home) { layout = layout.copy(home = page) }
        items += item(R.string.add_page_before) { addPage(page, Page()) }
        items += item(R.string.add_page_after) { addPage(page + 1, Page()) }
        if (layout.pages.none { it.appList }) items += item(R.string.add_app_list) { addPage(page + 1, Page(appList = true)) }
        if (page > 0) items += item(R.string.move_page_left) { movePage(page, page - 1) }
        if (page < layout.pages.lastIndex) items += item(R.string.move_page_right) { movePage(page, page + 1) }
        if (layout.pages.size > 1) {
            items += item(R.string.remove_page) {
                changeWithUndo(R.string.page_removed) { it.withoutPage(page) }
                pager.jump(page.coerceAtMost(layout.pages.lastIndex))
            }
        }
        menu.show(anchor, items)
    }

    private fun addPage(index: Int, page: Page) {
        layout = layout.plusPage(index, page)
        // The page on screen has moved if the new one went before it.
        if (index <= pager.current) pager.jump(pager.current + 1)
        pager.go(index)
    }

    private fun movePage(from: Int, to: Int) {
        layout = layout.withPageMoved(from, to)
        pager.jump(to)
    }

    // The bar at the bottom that offers to undo

    private val hideNotice = Runnable { notice.visibility = View.GONE }

    private fun changeWithUndo(message: Int, change: (Layout) -> Layout) {
        val before = layout
        layout = change(before)
        val after = layout
        showNotice(getString(R.string.undo_notice, getString(message)), 6000) {
            // Whatever else has changed since would be lost.
            if (layout === after) layout = before
        }
    }

    private fun showNotice(text: String, millis: Long, action: () -> Unit) {
        notice.text = text
        notice.visibility = View.VISIBLE
        notice.setOnClickListener {
            hideNotice.run()
            action()
        }
        notice.removeCallbacks(hideNotice)
        // Longer for those who told Android that they need it.
        val time = getSystemService(AccessibilityManager::class.java)
            .getRecommendedTimeoutMillis(millis.toInt(), AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS)
        notice.postDelayed(hideNotice, time.toLong())
    }

    // Icons

    /** Picks an icon for a tile, or for an app everywhere if there is no tile. */
    private fun pickIcon(id: AppId, page: Int?, tile: Tile?) {
        // The picker returns its intent, so that this activity needn't outlive it.
        val intent = Intent(this, IconPickerActivity::class.java)
            .putExtra(IconPickerActivity.LABEL, apps[id]?.label ?: "")
            .putExtra(ICON_APP, id.toString())
        if (page != null && tile != null) intent.putExtra(ICON_TILE, intArrayOf(page, tile.x, tile.y))
        startActivityForResult(intent, PICK_ICON)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (request != PICK_ICON || result != RESULT_OK || data == null) return
        val id = data.getStringExtra(ICON_APP) ?: return
        val choice = data.getStringExtra(IconPickerActivity.CHOICE)
        val place = data.getIntArrayExtra(ICON_TILE)
        layout = if (place != null) {
            val (page, x, y) = place
            val tile = layout.pages.getOrNull(page)?.tiles?.find { it.x == x && it.y == y } ?: return
            layout.withTile(page, tile, tile.copy(icon = choice))
        } else if (choice == null) {
            layout.copy(appIcons = layout.appIcons - id)
        } else {
            layout.copy(appIcons = layout.appIcons + (id to choice))
        }
    }

    // The first start

    private fun fillNewLayout() {
        if (!app.store.isNew || apps.list.isEmpty()) return
        layout = startingLayout()
        listenForWidgets()
    }

    /** The clock, the phone's main apps in the bottom row, and the app list on the next page. */
    private fun startingLayout(): Layout {
        val wanted = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY),
            Intent(Settings.ACTION_SETTINGS),
        )
        val found = wanted.mapNotNull { packageManager.resolveActivity(it, 0)?.activityInfo?.packageName }.distinct()
            .mapNotNull { pkg -> apps.list.find { it.id.pkg == pkg } }
        val base = layout
        val clock = ClockWidget.run { Tile((base.columns - w) / 2, 1, w, h, widget = id) }
        val bottom = grid(0)!!.visibleRows - 1
        val row = found.take(base.columns).mapIndexed { i, one -> Tile(i, bottom, 1, 1, app = one.id) }
        return base.withPage(0, Page(listOf(clock) + row))
    }

    override fun onResume() {
        super.onResume()
        root.post(::offerToBeDefault)
    }

    private fun offerToBeDefault() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) return
        showNotice(getString(R.string.make_default), 10_000) {
            @Suppress("DEPRECATION")
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 0)
        }
    }

    private companion object {
        const val PICK_ICON = 1
        const val ASK = 2
        const val ASK_AFTER_TAP = 3
        const val ICON_APP = "app"
        const val ICON_TILE = "tile"
    }
}
