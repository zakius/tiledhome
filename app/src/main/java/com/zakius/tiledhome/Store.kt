package com.zakius.tiledhome

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** Keeps the [Layout] in a file, and the pictures the user chose as icons beside it. */
class Store(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "layout.json"))
    private val writer = Executors.newSingleThreadExecutor()
    val pictures = File(context.filesDir, "pictures").apply { mkdirs() }

    /** False until the first layout is saved: then the launcher fills in a starting one. */
    var isNew = !file.baseFile.exists()
        private set

    var layout = (if (isNew) null else read()) ?: Layout(listOf(Page(), Page(appList = true)))
        set(value) {
            if (field == value) return
            field = value
            isNew = false
            writer.execute { write(value) }
        }

    /**
     * The saved layout, or null to start over. Android restarts a home screen that crashes, so a file it can't read
     * must not stop it; the file is kept aside.
     */
    private fun read() = try {
        Layout.fromJson(JSONObject(file.readFully().decodeToString()))
    } catch (_: Exception) {
        file.baseFile.renameTo(File(file.baseFile.path + ".broken"))
        isNew = true
        null
    }

    private fun write(layout: Layout) {
        val stream = try {
            file.startWrite()
        } catch (_: IOException) {
            return
        }
        try {
            stream.write(layout.toJson().toString().toByteArray())
            file.finishWrite(stream)
        } catch (_: IOException) {
            // Out of space: the last saved layout stays.
            file.failWrite(stream)
        }
    }

    /** The layout and the pictures it uses, as one file. */
    fun backup(): String {
        val used = layout.pages.flatMap { page -> page.tiles.map { it.icon } } + layout.appIcons.values
        val names = used.filterNotNull().filter { it.startsWith("file:") }.map { it.removePrefix("file:") }.toSet()
        val saved = JSONObject()
        for (name in names) {
            val picture = File(pictures, name)
            if (picture.exists()) saved.put(name, Base64.encodeToString(picture.readBytes(), Base64.NO_WRAP))
        }
        return JSONObject().put("layout", layout.toJson()).put("pictures", saved).toString()
    }

    /** Saves the pictures of a backup and returns its layout. Throws if [text] is not a backup. */
    fun readBackup(text: String): Layout {
        val json = JSONObject(text)
        val restored = Layout.fromJson(json.getJSONObject("layout"))
        val saved = json.getJSONObject("pictures")
        for (name in saved.keys()) {
            // The name comes from a file the user picked, so keep it from pointing outside the folder.
            File(pictures, File(name).name).writeBytes(Base64.decode(saved.getString(name), Base64.NO_WRAP))
        }
        return restored
    }
}
