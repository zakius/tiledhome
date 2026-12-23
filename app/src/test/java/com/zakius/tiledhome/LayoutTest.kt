package com.zakius.tiledhome

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LayoutTest {
    private val maps = AppId("com.maps", "com.maps.Main", 0)
    private val work = AppId("com.maps", "com.maps.Main", 10)
    private val layout = Layout(
        pages = listOf(
            Page(listOf(Tile(0, 0, 2, 1, app = maps, icon = "pack:p/i", showTitle = false, color = 0), Tile(2, 0, 1, 1, app = work))),
            Page(appList = true),
            Page(listOf(Tile(1, 2, 4, 2, widget = "clock"), Tile(0, 0, 1, 1, folder = listOf(maps, work), title = "Both"))),
        ),
        home = 1, columns = 7, iconPercent = 90, showTitles = true, tileColor = -1, iconPack = "p",
        appIcons = mapOf(maps.toString() to "file:a.png", work.toString() to "app"),
        hidden = setOf(maps, work),
    )

    @Test fun survivesJson() {
        assertEquals(layout, Layout.fromJson(JSONObject(layout.toJson().toString())))
        assertEquals(Layout(listOf(Page())), Layout.fromJson(JSONObject(Layout(listOf(Page())).toJson().toString())))
    }

    @Test fun readsLayoutsFromBeforeAppsCouldBeHidden() {
        val old = layout.toJson().apply { remove("hidden") }
        assertEquals(layout.copy(hidden = emptySet()), Layout.fromJson(JSONObject(old.toString())))
    }

    @Test fun refusesLayoutsThatWouldBreakTheLauncher() {
        fun refused(change: (JSONObject) -> Unit) {
            val json = JSONObject(layout.toJson().toString())
            change(json)
            assertThrows(Exception::class.java) { Layout.fromJson(json) }
        }
        fun tile(json: JSONObject) = json.getJSONArray("pages").getJSONObject(0).getJSONArray("tiles").getJSONObject(0)
        refused { it.put("columns", 0) }
        refused { it.put("iconPercent", 100_000) }
        refused { it.put("pages", JSONArray()) }
        refused { it.getJSONArray("pages").getJSONObject(0).put("appList", true) }
        refused { it.put("appIcons", JSONObject().put("nonsense", "app")) }
        refused { tile(it).put("icon", "pack:x") }
        refused { tile(it).put("w", 0) }
        refused { tile(it).put("x", 6) }
    }

    @Test fun homeStaysTheSamePageWhenPagesChange() {
        fun Layout.homePage() = pages[home]
        val home = layout.homePage()
        assertEquals(home, layout.plusPage(0, Page()).homePage())
        assertEquals(home, layout.plusPage(1, Page()).homePage())
        assertEquals(home, layout.plusPage(3, Page()).homePage())
        assertEquals(home, layout.withoutPage(0).homePage())
        assertEquals(home, layout.withoutPage(2).homePage())
        assertEquals(home, layout.withPageMoved(0, 2).homePage())
        assertEquals(home, layout.withPageMoved(1, 0).homePage())
        assertEquals(1, layout.copy(home = 2).withoutPage(2).home)
    }

    @Test fun uninstallingClearsOnlyThatProfile() {
        val left = layout.withoutPackage("com.maps", 0)
        assertEquals(listOf(work, work), left.pages.flatMap { it.tiles }.mapNotNull { it.app })
        assertEquals(setOf(work.toString()), left.appIcons.keys)
        assertEquals(setOf(work), left.hidden)
    }

    @Test fun appsJoinIntoFolders() {
        val folder = Tile(3, 3, 2, 2, app = maps, icon = "app").joinedBy(work)!!
        assertEquals(Tile(3, 3, 2, 2, folder = listOf(maps, work)), folder)
        assertEquals(null, folder.joinedBy(maps))
        assertEquals(null, Tile(0, 0, 1, 1, widget = "clock").joinedBy(maps))
    }

    @Test fun aFolderOfOneBecomesThatApp() {
        val folder = Tile(3, 3, 2, 2, folder = listOf(maps, work), title = "Both")
        val left = Layout(listOf(Page(listOf(folder)))).withoutFolderApp(0, folder, maps)
        assertEquals(listOf(Tile(3, 3, 2, 2, app = work)), left.pages[0].tiles)
    }
}
