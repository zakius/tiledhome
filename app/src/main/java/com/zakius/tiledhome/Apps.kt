package com.zakius.tiledhome

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.icu.text.AlphabeticIndex
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.text.Collator
import java.util.Locale
import java.util.concurrent.Executors

/** An installed app. [stamp] changes when the app is updated, and [letter] is its heading in the app list. */
class InstalledApp(val id: AppId, val stamp: String, val letter: String, val label: String) {
    val folded by lazy(LazyThreadSafetyMode.NONE) { Search.fold(label) }
}

/**
 * The installed apps, sorted by name.
 *
 * Asking Android for them takes a call to another process and a look into every app, so the last answer is kept in a
 * file: the launcher starts from that, then checks it in the background.
 */
class Apps(private val context: Context, private val store: Store, private val icons: Icons) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val file = File(context.filesDir, "apps.tsv")

    var list: List<InstalledApp> = readFile()
        private set

    @Volatile
    private var byId = list.associateBy { it.id }

    /** Called on the main thread after [list] or an app's icon has changed. */
    var onChange: () -> Unit = {}

    init {
        launcherApps.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(pkg: String, user: UserHandle) {
                store.layout = store.layout.withoutPackage(pkg, serial(user))
                refresh()
            }
            override fun onPackageAdded(pkg: String, user: UserHandle) = refresh()
            override fun onPackageChanged(pkg: String, user: UserHandle) {
                if (pkg == store.layout.iconPack) {
                    icons.clear()
                    onChange()
                }
                refresh()
            }
            override fun onPackagesAvailable(pkgs: Array<String>, user: UserHandle, replacing: Boolean) = refresh()
            override fun onPackagesUnavailable(pkgs: Array<String>, user: UserHandle, replacing: Boolean) = refresh()
        }, main)
        val profiles = IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
        }
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }, profiles)
    }

    operator fun get(id: AppId?) = byId[id]

    fun refresh() = worker.execute {
        val language = Locale.getDefault().toLanguageTag()
        val old = byId
        val sameLanguage = language == readLanguage()
        val index = AlphabeticIndex<Any>(Locale.getDefault()).addLabels(Locale.ENGLISH).buildImmutableIndex()
        val found = mutableListOf<InstalledApp>()
        for (user in launcherApps.profiles) {
            val serial = serial(user)
            for (info in launcherApps.getActivityList(null, user)) {
                if (info.componentName.packageName == context.packageName) continue
                val id = AppId(info.componentName.packageName, info.componentName.className, serial)
                // Android installs every update to a new folder.
                val stamp = info.applicationInfo.sourceDir
                val known = old[id]
                if (known != null && known.stamp == stamp && sameLanguage) {
                    found += known
                    continue
                }
                if (known != null && known.stamp != stamp) icons.forget(id)
                val label = info.label.toString().replace(Regex("\\s+"), " ").trim()
                val letter = index.getBucket(index.getBucketIndex(label)).label.takeIf { it != "…" } ?: "#"
                found += InstalledApp(id, stamp, letter, label)
            }
        }
        val collator = Collator.getInstance()
        // Digits and symbols sort first, under "#".
        found.sortWith(compareBy<InstalledApp> { it.letter != "#" }.thenBy(collator) { it.label })
        main.post {
            if (found == list) return@post
            list = found
            byId = found.associateBy { it.id }
            worker.execute { writeFile(language, found) }
            onChange()
        }
    }

    private fun readLanguage() = if (file.exists()) file.useLines { it.firstOrNull() } else null

    /** The apps as they were last time. Without a whole file there are none, until [refresh] is done. */
    private fun readFile(): List<InstalledApp> {
        if (!file.exists()) return emptyList()
        val lines = file.readLines().drop(1).map { it.split('\t') }
        if (lines.any { it.size != 4 }) return emptyList()
        return lines.map { (id, stamp, letter, label) -> InstalledApp(AppId.parse(id), stamp, letter, label) }
    }

    private fun writeFile(language: String, apps: List<InstalledApp>) {
        val text = apps.joinToString("\n", "$language\n") { "${it.id}\t${it.stamp}\t${it.letter}\t${it.label}" }
        val new = File(context.filesDir, "apps.tsv.new")
        try {
            new.writeText(text)
            new.renameTo(file)
        } catch (_: IOException) {
            // Out of space: the next start begins with the older list.
        }
    }

    private fun serial(user: UserHandle) = userManager.getSerialNumberForUser(user)

    /** The app's profile, or null if it has been removed. */
    fun user(id: AppId): UserHandle? = userManager.getUserForSerialNumber(id.user)

    fun launch(id: AppId, from: Rect, options: Bundle?) = tryToOpen {
        launcherApps.startMainActivity(ComponentName(id.pkg, id.cls), user(id) ?: throw ActivityNotFoundException(), from, options)
    }

    fun showInfo(id: AppId, from: Rect) = tryToOpen {
        launcherApps.startAppDetailsActivity(ComponentName(id.pkg, id.cls), user(id) ?: throw ActivityNotFoundException(), from, null)
    }

    fun launch(shortcut: ShortcutInfo, from: Rect) = tryToOpen { launcherApps.startShortcut(shortcut, from, null) }

    /** The app's own shortcuts. Android gives them only to the default home app. */
    fun shortcuts(id: AppId): List<ShortcutInfo> {
        val user = user(id) ?: return emptyList()
        if (!launcherApps.hasShortcutHostPermission() || !userManager.isUserUnlocked(user)) return emptyList()
        val query = LauncherApps.ShortcutQuery()
            .setActivity(ComponentName(id.pkg, id.cls))
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST)
        return launcherApps.getShortcuts(query, user).orEmpty().filter { it.isEnabled }.sortedBy { it.rank }
    }

    fun shortcutIcon(shortcut: ShortcutInfo) = launcherApps.getShortcutIconDrawable(shortcut, 0)

    private fun tryToOpen(open: () -> Unit) {
        try {
            open()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        }
    }
}
