package com.zakius.tiledhome

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.lang.ref.WeakReference
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * App icons at the exact size they are shown.
 *
 * Drawing one means opening its app and often an icon pack, so each finished icon is kept in the cache folder as bare
 * pixels, which load fast enough to be in the first frame.
 */
class Icons(private val context: Context, private val store: Store) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val folder = File(context.cacheDir, "icons").apply { mkdirs() }

    /** Counts [clear], so that an icon drawn before it isn't kept after it. */
    @Volatile
    private var round = 0

    /** Icons in use. Only for the main thread. */
    private val loaded = HashMap<String, WeakReference<Bitmap>>()

    /** The pack used last. Only for [worker]. */
    private var pack: IconPack? = null

    /**
     * The icon of [app], or null if it isn't ready; then [onReady] is called on the main thread once it is, or not at
     * all if there is no icon to show.
     *
     * [choice] is what the user picked: null for the icon pack's or the app's own, `app` for the app's own even with a
     * pack, `pack:<package>/<drawable>` for an icon from a pack, or `file:<name>` for a picture.
     *
     * With [now], an icon from the cache folder is read at once instead of in the background.
     */
    fun get(app: AppId, choice: String?, size: Int, now: Boolean, onReady: (Bitmap) -> Unit): Bitmap? {
        val source = choice ?: store.layout.appIcons[app.toString()] ?: store.layout.iconPack?.let { "from:$it" } ?: "app"
        val file = "${hash(app.toString())}-${hash(source)}-$size"
        loaded[file]?.get()?.let { return it }
        if (now) read(file, size)?.let { return keep(file, it) }
        val asked = round
        worker.execute {
            val icon = read(file, size) ?: drawSafely(app, source, size)?.also { if (asked == round) write(file, it) } ?: return@execute
            main.post { if (asked == round) onReady(keep(file, icon)) }
        }
        return null
    }

    private fun keep(file: String, icon: Bitmap): Bitmap {
        loaded[file]?.get()?.let { return it }
        icon.prepareToDraw()
        loaded[file] = WeakReference(icon)
        return icon
    }

    /** Drops the icons of an app that was updated. Not for the main thread. */
    fun forget(app: AppId) {
        val prefix = hash(app.toString())
        folder.listFiles().orEmpty().filter { it.name.startsWith(prefix) }.forEach { it.delete() }
        main.post { loaded.keys.removeAll { it.startsWith(prefix) } }
    }

    /** Drops all icons, for when their size or pack has changed. */
    fun clear() {
        round++
        loaded.clear()
        // Moved aside at once, because whoever calls this asks for the new icons next.
        val old = File(context.cacheDir, "icons.old.$round")
        folder.renameTo(old)
        folder.mkdirs()
        worker.execute {
            pack = null
            old.deleteRecursively()
        }
    }

    private fun read(name: String, size: Int): Bitmap? {
        val file = File(folder, name)
        if (file.length() != size * size * 4L) return null
        val icon = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            FileInputStream(file).channel.use {
                icon.copyPixelsFromBuffer(it.map(FileChannel.MapMode.READ_ONLY, 0, size * size * 4L))
            }
        } catch (_: IOException) {
            // Android may empty the cache folder at any time.
            return null
        }
        return icon
    }

    private fun write(name: String, icon: Bitmap) {
        val pixels = java.nio.ByteBuffer.allocate(icon.byteCount)
        icon.copyPixelsToBuffer(pixels)
        // Written aside first, so that a process killed midway leaves no half icon behind.
        val new = File(folder, "new")
        try {
            new.writeBytes(pixels.array())
            new.renameTo(File(folder, name))
        } catch (_: IOException) {
            // Out of space: the icon is drawn again next time.
        }
    }

    /** An icon pack is another app's data, which can be broken in any way. Then the app keeps its own icon. */
    private fun drawSafely(app: AppId, source: String, size: Int) = try {
        draw(app, source, size)
    } catch (_: Exception) {
        try {
            draw(app, "app", size)
        } catch (_: Exception) {
            null
        }
    }

    private fun draw(app: AppId, source: String, size: Int): Bitmap? {
        val icon = when {
            source.startsWith("file:") -> picture(source.removePrefix("file:"))
            source.startsWith("pack:") -> {
                val (pkg, name) = source.removePrefix("pack:").split('/')
                open(pkg)?.load(name)
            }
            source.startsWith("from:") -> return fromPack(app, source.removePrefix("from:"), size)
            else -> null
        } ?: own(app) ?: return null
        return badge(app, bitmap(icon, size))
    }

    private fun fromPack(app: AppId, pkg: String, size: Int): Bitmap? {
        val pack = open(pkg)
        val known = pack?.drawableFor(app)?.let(pack::load)
        val icon = known ?: own(app) ?: return null
        if (pack == null || known != null || pack.backs.isEmpty()) return badge(app, bitmap(icon, size))

        // The app isn't in the pack: put its own icon between the pack's back and front.
        val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val edge = size * (1 - pack.scale) / 2
        canvas.save()
        canvas.translate(edge, edge)
        canvas.drawBitmap(bitmap(icon, (size * pack.scale).toInt().coerceAtLeast(1)), 0f, 0f, null)
        canvas.restore()
        pack.mask?.let(pack::load)?.let {
            canvas.drawBitmap(bitmap(it, size), 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
        }
        val back = pack.backs[Math.floorMod(app.hashCode(), pack.backs.size)]
        pack.load(back)?.let {
            canvas.drawBitmap(bitmap(it, size), 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER) })
        }
        pack.front?.let(pack::load)?.let { canvas.drawBitmap(bitmap(it, size), 0f, 0f, null) }
        return badge(app, result)
    }

    private fun own(app: AppId): Drawable? {
        val user = userManager.getUserForSerialNumber(app.user) ?: return null
        val intent = Intent(Intent.ACTION_MAIN).setComponent(ComponentName(app.pkg, app.cls))
        return launcherApps.resolveActivity(intent, user)?.getIcon(IconPack.ICON_DENSITY)
    }

    private fun open(pkg: String): IconPack? {
        if (pack?.pkg != pkg) {
            pack = try {
                IconPack(context, pkg)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
        return pack
    }

    private fun picture(name: String): Drawable? =
        BitmapFactory.decodeFile(File(store.pictures, name).path)?.let { BitmapDrawable(context.resources, it) }

    /** Adds the work profile's briefcase where one belongs. */
    private fun badge(app: AppId, icon: Bitmap): Bitmap {
        val user = userManager.getUserForSerialNumber(app.user) ?: return icon
        if (user == android.os.Process.myUserHandle()) return icon
        return bitmap(context.packageManager.getUserBadgedIcon(BitmapDrawable(context.resources, icon), user), icon.width)
    }

    companion object {
        fun bitmap(drawable: Drawable, size: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            (drawable as? BitmapDrawable)?.setFilterBitmap(true)
            // Icons that aren't square keep their shape.
            val width = drawable.intrinsicWidth
            val height = drawable.intrinsicHeight
            val longest = maxOf(width, height)
            if (width > 0 && height > 0) {
                val left = (size - size * width / longest) / 2
                val top = (size - size * height / longest) / 2
                drawable.setBounds(left, top, size - left, size - top)
            } else {
                drawable.setBounds(0, 0, size, size)
            }
            drawable.draw(Canvas(bitmap))
            return bitmap
        }

        private fun hash(text: String) =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }
}
