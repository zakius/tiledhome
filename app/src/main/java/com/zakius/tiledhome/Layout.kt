package com.zakius.tiledhome

import org.json.JSONArray
import org.json.JSONObject

/** An app's launchable activity. [user] is the serial number of its profile, which survives a reboot. */
data class AppId(val pkg: String, val cls: String, val user: Long) {
    override fun toString() = "$pkg/$cls#$user"

    companion object {
        fun parse(text: String): AppId {
            val slash = text.indexOf('/')
            val hash = text.lastIndexOf('#')
            return AppId(text.substring(0, slash), text.substring(slash + 1, hash), text.substring(hash + 1).toLong())
        }
    }
}

/**
 * A tile on a page, in grid cells. It shows one of [app], the [widget] with that id, or the apps of a [folder], which
 * [title] names.
 *
 * [icon], [showTitle] and [color] override the settings for this tile; null follows them. An icon is written as
 * described at [Icons.get].
 */
data class Tile(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val app: AppId? = null,
    val widget: String? = null,
    val folder: List<AppId>? = null,
    val title: String? = null,
    val icon: String? = null,
    val showTitle: Boolean? = null,
    val color: Int? = null,
) {
    /** This tile with [new] added to its folder, or made into a folder of both apps. Null if it can't take the app. */
    fun joinedBy(new: AppId): Tile? {
        val apps = folder ?: listOfNotNull(app)
        if (apps.isEmpty() || new in apps) return null
        return copy(app = null, icon = null, folder = apps + new)
    }

    /** This folder with only [apps]. A folder of one becomes that app, and an empty one is gone. */
    fun withFolder(apps: List<AppId>) = when (apps.size) {
        0 -> null
        1 -> copy(app = apps[0], folder = null, title = null)
        else -> copy(folder = apps)
    }
}

/** One screen: a grid of [tiles], or the list of all apps. */
data class Page(val tiles: List<Tile> = emptyList(), val appList: Boolean = false)

/** Everything the user has arranged or set. It never changes in place, so an older one is all that undo needs. */
data class Layout(
    val pages: List<Page>,
    val home: Int = 0,
    val columns: Int = 6,
    val iconPercent: Int = 80,
    val showTitles: Boolean = false,
    val tileColor: Int = 0,
    val iconPack: String? = null,
    /** Icons chosen for an app, for the app list and for tiles without their own. Keyed by [AppId] as text. */
    val appIcons: Map<String, String> = emptyMap(),
    /** Apps left out of the app list. A search still finds them. */
    val hidden: Set<AppId> = emptySet(),
) {
    fun withPage(index: Int, page: Page) = copy(pages = pages.toMutableList().also { it[index] = page })

    fun withTile(page: Int, old: Tile, new: Tile) =
        withPage(page, pages[page].copy(tiles = pages[page].tiles.map { if (it == old) new else it }))

    fun withoutTile(page: Int, tile: Tile) = withPage(page, pages[page].copy(tiles = pages[page].tiles - tile))

    fun withoutFolderApp(page: Int, folder: Tile, app: AppId): Layout {
        val left = folder.withFolder(folder.folder.orEmpty() - app) ?: return withoutTile(page, folder)
        return withTile(page, folder, left)
    }

    fun plusTile(page: Int, tile: Tile) = withPage(page, pages[page].copy(tiles = pages[page].tiles + tile))

    fun withColumns(columns: Int) =
        copy(columns = columns, pages = pages.map { it.copy(tiles = Grid.reflow(it.tiles, columns)) })

    fun plusPage(index: Int, page: Page) =
        copy(pages = pages.toMutableList().also { it.add(index, page) }, home = if (home >= index) home + 1 else home)

    fun withoutPage(index: Int): Layout {
        val pages = pages.toMutableList().also { it.removeAt(index) }
        return copy(pages = pages, home = (if (home > index) home - 1 else home).coerceAtMost(pages.lastIndex))
    }

    fun withPageMoved(from: Int, to: Int): Layout {
        val order = pages.indices.toMutableList().also { it.add(to, it.removeAt(from)) }
        return copy(pages = order.map { pages[it] }, home = order.indexOf(home))
    }

    fun withoutPackage(pkg: String, user: Long): Layout {
        fun gone(app: AppId?) = app != null && app.pkg == pkg && app.user == user
        return copy(
            pages = pages.map { page ->
                page.copy(tiles = page.tiles.filterNot { gone(it.app) }.mapNotNull { tile ->
                    if (tile.folder?.any(::gone) == true) tile.withFolder(tile.folder.filterNot(::gone)) else tile
                })
            },
            appIcons = appIcons.filterKeys { !gone(AppId.parse(it)) },
            hidden = hidden.filterNot(::gone).toSet(),
        )
    }

    fun toJson() = JSONObject()
        .put("version", 1)
        .put("home", home)
        .put("columns", columns)
        .put("iconPercent", iconPercent)
        .put("showTitles", showTitles)
        .put("tileColor", tileColor)
        .putOpt("iconPack", iconPack)
        .put("appIcons", JSONObject(appIcons))
        .put("hidden", JSONArray(hidden.map { it.toString() }))
        .put("pages", JSONArray(pages.map { page ->
            JSONObject().put("appList", page.appList).put("tiles", JSONArray(page.tiles.map { tile ->
                JSONObject()
                    .put("x", tile.x).put("y", tile.y).put("w", tile.w).put("h", tile.h)
                    .putOpt("app", tile.app?.toString())
                    .putOpt("widget", tile.widget)
                    .putOpt("folder", tile.folder?.let { apps -> JSONArray(apps.map { it.toString() }) })
                    .putOpt("title", tile.title)
                    .putOpt("icon", tile.icon)
                    .putOpt("showTitle", tile.showTitle)
                    .putOpt("color", tile.color)
            }))
        }))

    /** Throws unless this is a layout the launcher could have made: a backup may have been edited or damaged. */
    private fun checked(): Layout {
        val tiles = pages.flatMap { it.tiles }
        require(columns in COLUMNS && iconPercent in ICON_PERCENT)
        require(pages.count { it.appList } <= 1)
        require(tiles.all { it.x >= 0 && it.y in 0..MOST_ROWS && it.w >= 1 && it.h in 1..MOST_ROWS && it.x + it.w <= columns })
        require(tiles.all { it.folder == null || it.folder.size > 1 })
        require((tiles.mapNotNull { it.icon } + appIcons.values).all(iconChoice::matches))
        appIcons.keys.forEach(AppId::parse)
        return this
    }

    companion object {
        val COLUMNS = 3..14
        val ICON_PERCENT = 40..100

        /** Far more than anyone scrolls down, and few enough to never overflow. */
        private const val MOST_ROWS = 10_000

        /** What [Icons.get] takes as a choice. */
        private val iconChoice = Regex("app|file:.+|pack:[^/]+/.+")

        /** Throws if [json] doesn't hold a whole, valid layout. */
        fun fromJson(json: JSONObject): Layout {
            val pages = json.getJSONArray("pages").objects().map { page ->
                Page(page.getJSONArray("tiles").objects().map { tile ->
                    Tile(
                        tile.getInt("x"), tile.getInt("y"), tile.getInt("w"), tile.getInt("h"),
                        app = tile.text("app")?.let(AppId::parse),
                        widget = tile.text("widget"),
                        folder = tile.optJSONArray("folder")?.apps(),
                        title = tile.text("title"),
                        icon = tile.text("icon"),
                        showTitle = if (tile.has("showTitle")) tile.getBoolean("showTitle") else null,
                        color = if (tile.has("color")) tile.getInt("color") else null,
                    )
                }, page.getBoolean("appList"))
            }
            val icons = json.getJSONObject("appIcons")
            return Layout(
                pages = pages,
                home = json.getInt("home").coerceIn(pages.indices),
                columns = json.getInt("columns"),
                iconPercent = json.getInt("iconPercent"),
                showTitles = json.getBoolean("showTitles"),
                tileColor = json.getInt("tileColor"),
                iconPack = json.text("iconPack"),
                appIcons = icons.keys().asSequence().associateWith { icons.getString(it) },
                // Not in layouts from before 0.1.3.
                hidden = json.optJSONArray("hidden")?.apps().orEmpty().toSet(),
            ).checked()
        }

        private fun JSONObject.text(name: String) = if (has(name)) getString(name) else null
        private fun JSONArray.apps() = List(length()) { AppId.parse(getString(it)) }
        private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    }
}
