package com.zakius.tiledhome

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** Picks one icon: from any installed pack, from a picture, or back to the usual one. */
class IconPickerActivity : Activity() {
    private val density get() = resources.displayMetrics.density
    private val worker = Executors.newSingleThreadExecutor()

    /** The pack on show and the names of its icons. */
    private var pack: IconPack? = null
    private var names = emptyList<String>()
    private var shown = emptyList<String>()
    private lateinit var search: EditText

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)

        fun button(label: Int, onClick: () -> Unit) = Button(this, null, android.R.attr.buttonBarButtonStyle).apply {
            setText(label)
            setOnClickListener { onClick() }
        }
        val sources = LinearLayout(this).apply {
            addView(button(R.string.usual_icon) { finishWith(null) })
            addView(button(R.string.app_icon) { finishWith("app") })
            addView(button(R.string.picture) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*"), PICTURE)
            })
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(sources)
        }
        setContentView(content)
        worker.execute {
            val packs = IconPack.installed(this)
            if (packs.isEmpty()) return@execute
            runOnUiThread {
                if (!isDestroyed && !isFinishing) showPacks(content, packs)
            }
        }
    }

    private fun showPacks(content: LinearLayout, packs: List<Pair<String, String>>) {
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, Array(packs.size) { packs[it].second })
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = open(packs[position].first)
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
            setSelection(packs.indexOfFirst { it.first == (application as App).store.layout.iconPack }.coerceAtLeast(0))
        }
        search = EditText(this).apply {
            setHint(R.string.search_icons)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable) = filter()
            })
        }
        val cell = (64 * density).toInt()
        val grid = GridView(this).apply {
            adapter = icons
            columnWidth = cell
            numColumns = GridView.AUTO_FIT
            isFastScrollEnabled = true
            // Packs are often all white or all black; both show on this.
            setBackgroundColor(0xFF707070.toInt())
            setOnItemClickListener { _, _, position, _ -> finishWith("pack:${pack!!.pkg}/${shown[position]}") }
        }
        content.addView(spinner)
        content.addView(search)
        content.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun open(pkg: String) = worker.execute {
        val opened = try {
            IconPack(this, pkg)
        } catch (_: Exception) {
            // Broken, or uninstalled a moment ago.
            return@execute
        }
        // Icons named after the app come first. Names use underscores: "google_maps".
        val words = Search.fold(intent.getStringExtra(LABEL)!!).split(Regex("[^a-z0-9]+")).filter { it.length > 2 }
        val sorted = opened.names().sortedByDescending { name -> words.count { it in name } }
        runOnUiThread {
            pack = opened
            names = sorted
            filter()
        }
    }

    private fun filter() {
        val wanted = Search.fold(search.text.toString()).trim().replace(' ', '_')
        shown = names.filter { wanted in it }
        icons.notifyDataSetChanged()
    }

    private val icons = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, old: View?, parent: ViewGroup): View {
            val size = (64 * density).toInt()
            val view = old as? ImageView ?: ImageView(parent.context).apply {
                val space = (8 * density).toInt()
                setPadding(space, space, space, space)
                layoutParams = AbsListView.LayoutParams(size, size)
            }
            val name = shown[position]
            val from = pack!!
            view.tag = name
            view.contentDescription = name
            view.setImageDrawable(null)
            worker.execute {
                // Scrolled past before its turn came.
                if (view.tag != name) return@execute
                val icon = try {
                    from.load(name)?.let { Icons.bitmap(it, (48 * density).toInt()) }
                } catch (_: Exception) {
                    null
                } ?: return@execute
                runOnUiThread { if (view.tag == name) view.setImageBitmap(icon) }
            }
            return view
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val picture = data?.data
        if (request != PICTURE || result != RESULT_OK || picture == null) return
        try {
            val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, picture)) { decoder, info, _ ->
                val scale = PICTURE_SIZE.toFloat() / maxOf(info.size.width, info.size.height)
                if (scale < 1) {
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1),
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val name = "${System.currentTimeMillis()}.png"
            File((application as App).store.pictures, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            finishWith("file:$name")
        } catch (_: IOException) {
            Toast.makeText(this, R.string.picture_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun finishWith(choice: String?) {
        setResult(RESULT_OK, Intent(intent).putExtra(CHOICE, choice))
        finish()
    }

    companion object {
        /** In: the app's name. */
        const val LABEL = "label"

        /** Out: the icon as [Icons.get] describes it, or null for the usual one. */
        const val CHOICE = "choice"
        private const val PICTURE = 1

        /** Large enough for an icon on a tile across the whole screen of most phones. */
        private const val PICTURE_SIZE = 512
    }
}
