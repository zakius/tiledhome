package com.zakius.tiledhome

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.util.Xml
import org.xmlpull.v1.XmlPullParser

/**
 * An installed icon pack, in the format ADW Launcher started and every pack since follows: `appfilter.xml` maps
 * activities to drawables, and `drawable.xml` lists the drawables worth offering for a manual choice.
 */
class IconPack(context: Context, val pkg: String) {
    private val resources: Resources = context.packageManager.getResourcesForApplication(pkg)
    private val byActivity = HashMap<String, String>()

    /** What the pack dresses the icons of apps it doesn't know in. */
    val backs = mutableListOf<String>()
    var mask: String? = null
        private set
    var front: String? = null
        private set
    var scale = 1f
        private set

    init {
        forEachTag("appfilter") { tag, attribute ->
            when (tag) {
                "item" -> {
                    val drawable = attribute("drawable")
                    val activity = attribute("component")?.let(::activityName)
                    if (drawable != null && activity != null) byActivity.putIfAbsent(activity, drawable)
                }
                // Packs with several backs number them img1, img2 and so on.
                "iconback" -> backs += (1..9).mapNotNull { attribute("img$it") } + listOfNotNull(attribute("img"))
                "iconmask" -> mask = attribute("img1") ?: attribute("img")
                "iconupon" -> front = attribute("img1") ?: attribute("img")
                "scale" -> scale = attribute("factor")?.toFloatOrNull()?.coerceIn(0.1f, 1.5f) ?: 1f
            }
        }
    }

    fun drawableFor(app: AppId) = byActivity["${app.pkg}/${app.cls}"]

    /** The names of all the pack's icons, in the pack's order. */
    fun names(): List<String> {
        val names = LinkedHashSet<String>()
        forEachTag("drawable") { tag, attribute -> if (tag == "item") attribute("drawable")?.let(names::add) }
        return (names + byActivity.values).distinct()
    }

    @SuppressLint("DiscouragedApi") // Another app's drawable can only be found by name.
    fun load(name: String): Drawable? {
        val id = resources.getIdentifier(name, "drawable", pkg)
        return if (id == 0) null else resources.getDrawableForDensity(id, ICON_DENSITY, null)
    }

    @SuppressLint("DiscouragedApi")
    private fun forEachTag(file: String, visit: (tag: String, attribute: (String) -> String?) -> Unit) {
        val id = resources.getIdentifier(file, "xml", pkg)
        if (id != 0) {
            resources.getXml(id).use { read(it, visit) }
        } else if ("$file.xml" in resources.assets.list("").orEmpty()) {
            resources.assets.open("$file.xml").use { stream ->
                read(Xml.newPullParser().apply { setInput(stream, null) }, visit)
            }
        }
    }

    private fun read(parser: XmlPullParser, visit: (String, (String) -> String?) -> Unit) {
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG) visit(parser.name) { parser.getAttributeValue(null, it) }
        }
    }

    companion object {
        /** Packs ship icons for the sharpest screens; ask for those, since a tile can be larger than an icon. */
        const val ICON_DENSITY = 640

        private val themeActions = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME")

        /** Package name and label in display order. Queries the package manager, so call on a worker. */
        fun installed(context: Context): List<Pair<String, String>> {
            val packs = themeActions.flatMap { context.packageManager.queryIntentActivities(Intent(it), 0) }
            return packs.distinctBy { it.activityInfo.packageName }
                .map { it.activityInfo.packageName to it.loadLabel(context.packageManager).toString() }
                .sortedBy { it.second.lowercase() }
        }

        /** "ComponentInfo{com.app/.Main}" as "com.app/com.app.Main", or null for entries such as ":BROWSER". */
        fun activityName(component: String): String? {
            val name = component.substringAfter('{', "").substringBefore('}')
            val slash = name.indexOf('/')
            if (slash < 1) return null
            val pkg = name.substring(0, slash)
            val cls = name.substring(slash + 1)
            return if (cls.startsWith('.')) "$pkg/$pkg$cls" else "$pkg/$cls"
        }
    }
}
