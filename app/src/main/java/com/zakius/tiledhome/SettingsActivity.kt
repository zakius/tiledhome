package com.zakius.tiledhome

import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import java.time.LocalDate
import kotlin.concurrent.thread

class SettingsActivity : Activity() {
    private val app get() = application as App
    private val density get() = resources.displayMetrics.density
    private lateinit var rows: LinearLayout
    private var report: String? = null

    /** Changes a setting. Icons are kept per size and pack, so most changes start them afresh. */
    private fun change(clearIcons: Boolean = false, change: (Layout) -> Layout) {
        app.store.layout = change(app.store.layout)
        if (clearIcons) app.icons.clear()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroller = ScrollView(this).apply {
            clipToPadding = false
            fitsSystemWindows = true
            addView(rows)
        }
        setContentView(scroller)
        rows.post {
            thread {
                val saved = CrashLog.read(application) ?: return@thread
                runOnUiThread {
                    report = saved
                    crashRow(saved)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        fill()
    }

    private fun fill() {
        val layout = app.store.layout
        rows.removeAllViews()

        val roles = getSystemService(RoleManager::class.java)
        if (roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
            row(R.string.set_default, getString(R.string.set_default_why)) {
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), SET_DEFAULT)
            }
        }
        slider(R.string.columns, Layout.COLUMNS, layout.columns) { value -> change(clearIcons = true) { it.withColumns(value) } }
        slider(R.string.icon_size, Layout.ICON_PERCENT, layout.iconPercent, "%") { value ->
            change(clearIcons = true) { it.copy(iconPercent = value) }
        }
        val pack = layout.iconPack?.let { IconPack.installed(this)[it] } ?: getString(R.string.no_icon_pack)
        row(R.string.icon_pack, pack) { choosePack() }
        rows.addView(Switch(this).apply {
            setText(R.string.show_titles)
            textSize = 16f
            isChecked = layout.showTitles
            style(this)
            setOnCheckedChangeListener { _, on -> change(clearIcons = true) { it.copy(showTitles = on) } }
        })
        row(R.string.tile_background, getString(R.string.tile_background_why))
        rows.addView(Menu.swatches(this) { color -> change(clearIcons = true) { it.copy(tileColor = color) } }.apply {
            setPadding((21 * density).toInt(), 0, 0, (12 * density).toInt())
        })
        row(R.string.back_up, getString(R.string.back_up_why)) {
            val name = "tiledhome-${LocalDate.now()}.json"
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, name), BACK_UP,
            )
        }
        row(R.string.restore, getString(R.string.restore_why)) {
            // Many file apps don't know the type of a .json file.
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), RESTORE)
        }
        report?.let(::crashRow)
    }

    private fun crashRow(text: String) {
        row(R.string.last_crash, text.substringBefore('\n')) {
            AlertDialog.Builder(this).setTitle(R.string.last_crash).setMessage(text)
                .setPositiveButton(android.R.string.copy) { _, _ ->
                    val clip = ClipData.newPlainText(getString(R.string.last_crash), text)
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
    }

    private fun style(view: View) {
        val space = (24 * density).toInt()
        view.setPadding(space, (12 * density).toInt(), space, (12 * density).toInt())
        view.minimumHeight = (56 * density).toInt()
    }

    private fun row(title: Int, detail: String, onClick: (() -> Unit)? = null) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            style(this)
            addView(TextView(context).apply {
                setText(title)
                textSize = 16f
                setTextColor(color(android.R.attr.textColorPrimary))
            })
            addView(TextView(context).apply {
                text = detail
                textSize = 13f
            })
        }
        if (onClick != null) {
            val touch = TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, touch, true)
            row.setBackgroundResource(touch.resourceId)
            row.setOnClickListener { onClick() }
        }
        rows.addView(row)
    }

    private fun color(attribute: Int) = obtainStyledAttributes(intArrayOf(attribute)).run {
        getColor(0, 0).also { recycle() }
    }

    private fun slider(title: Int, range: IntRange, value: Int, unit: String = "", onSet: (Int) -> Unit) {
        val label = TextView(this).apply {
            textSize = 16f
            setTextColor(color(android.R.attr.textColorPrimary))
        }
        fun show(now: Int) {
            label.text = getString(R.string.setting_value, getString(title), "$now$unit")
        }
        show(value)
        val bar = SeekBar(this).apply {
            min = range.first
            max = range.last
            progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, now: Int, fromUser: Boolean) = show(now)
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = onSet(bar.progress)
            })
        }
        rows.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            style(this)
            addView(label)
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (40 * density).toInt()))
        })
    }

    private fun choosePack() {
        val packs = IconPack.installed(this).toList().sortedBy { it.second.lowercase() }
        val names = listOf(getString(R.string.no_icon_pack)) + packs.map { it.second }
        val current = packs.indexOfFirst { it.first == app.store.layout.iconPack } + 1
        AlertDialog.Builder(this).setTitle(R.string.icon_pack)
            .setSingleChoiceItems(names.toTypedArray(), current) { dialog, i ->
                change(clearIcons = true) { it.copy(iconPack = packs.getOrNull(i - 1)?.first) }
                dialog.dismiss()
                fill()
            }.show()
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val file = data?.data
        if (result != RESULT_OK || file == null) return
        when (request) {
            BACK_UP -> backUp(file)
            RESTORE -> restore(file)
        }
    }

    // Files can be in the cloud, so both read and write in the background.

    private fun backUp(file: Uri) = thread {
        val message = try {
            contentResolver.openOutputStream(file, "wt")!!.use { it.write(app.store.backup().toByteArray()) }
            R.string.backed_up
        } catch (_: IOException) {
            R.string.back_up_failed
        }
        runOnUiThread { say(message) }
    }

    private fun restore(file: Uri) = thread {
        val restored = try {
            app.store.readBackup(contentResolver.openInputStream(file)!!.use { it.readBytes().decodeToString() })
        } catch (_: Exception) {
            // Any file can be picked, and there are as many ways to fail as kinds of files.
            null
        }
        runOnUiThread {
            if (restored != null) {
                change(clearIcons = true) { restored }
                fill()
            }
            say(if (restored != null) R.string.restored else R.string.restore_failed)
        }
    }

    private fun say(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val SET_DEFAULT = 1
        const val BACK_UP = 2
        const val RESTORE = 3
    }
}
