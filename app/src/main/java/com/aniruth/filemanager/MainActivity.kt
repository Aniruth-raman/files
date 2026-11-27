package com.aniruth.filemanager

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.aniruth.filemanager.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var recentAdapter: TileAdapter
    private lateinit var favoriteAdapter: TileAdapter

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        Ui.applyInsets(b.root)

        recentAdapter = TileAdapter(this, lifecycleScope).apply {
            onOpen = { open(it) }
            onLongPress = { entryActions(it) }
        }
        favoriteAdapter = TileAdapter(this, lifecycleScope).apply {
            onOpen = { open(it) }
            onLongPress = { entryActions(it) }
        }
        b.recentList.adapter = recentAdapter
        b.favoritesList.adapter = favoriteAdapter

        buildCategories()

        b.btnSearch.setOnClickListener { openBrowser(Intent(this, BrowserActivity::class.java).putExtra(BrowserActivity.EXTRA_SEARCH, true)) }
        b.recentMore.setOnClickListener {
            openBrowser(Intent(this, BrowserActivity::class.java).putExtra(BrowserActivity.EXTRA_RECENT, true))
        }
        b.internalRow.setOnClickListener { browseRoot() }
        b.trashRow.setOnClickListener { startActivity(Intent(this, TrashActivity::class.java)) }
        b.btnGrant.setOnClickListener { requestAllFiles() }
        b.btnMore.setOnClickListener { showMenu() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val granted = Perms.hasAllFiles()
        b.permissionCard.visibility = if (granted) View.GONE else View.VISIBLE
        loadStorage()
        loadRecents()
        loadFavorites()
        loadCategorySizes()
        loadTrashCount()
        for (i in 0 until b.categoryGrid.childCount) {
            b.categoryGrid.getChildAt(i).alpha = if (granted) 1f else 0.5f
        }
        b.recentMore.visibility = if (granted) View.VISIBLE else View.GONE
    }

    private fun requestAllFiles() {
        runCatching { permissionLauncher.launch(Perms.allFilesIntent(this)) }
            .onFailure { Ui.toast(this, R.string.operation_failed) }
    }

    // ---- categories ----

    private class CategoryTile(val cat: Cat, val iconRes: Int, val colorRes: Int)

    private val tiles = listOf(
        CategoryTile(Cat.DOWNLOADS, R.drawable.ic_download, R.color.kind_doc),
        CategoryTile(Cat.DOCS, R.drawable.ic_doc, R.color.kind_archive),
        CategoryTile(Cat.IMAGES, R.drawable.ic_image, R.color.kind_image),
        CategoryTile(Cat.AUDIO, R.drawable.ic_audio, R.color.kind_audio),
        CategoryTile(Cat.VIDEOS, R.drawable.ic_video, R.color.kind_video),
        CategoryTile(Cat.APK, R.drawable.ic_apk, R.color.kind_apk)
    )

    private fun buildCategories() {
        b.categoryGrid.removeAllViews()
        for (tile in tiles) {
            val view = layoutInflater.inflate(R.layout.item_category, b.categoryGrid, false)
            val icon = view.findViewById<ImageView>(R.id.icon)
            val color = colorOf(tile.colorRes)
            icon.setImageResource(tile.iconRes)
            icon.imageTintList = ColorStateList.valueOf(color)
            icon.backgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, 46))
            view.findViewById<TextView>(R.id.label).text = tile.cat.title
            val params = GridLayout.LayoutParams()
            params.width = 0
            params.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            params.setMargins(0, 0, 0, 0)
            view.layoutParams = params
            view.setOnClickListener { openCategory(tile.cat) }
            b.categoryGrid.addView(view)
        }
    }

    private fun loadCategorySizes() {
        if (!Perms.hasAllFiles()) return
        lifecycleScope.launch {
            val sizes = withContext(Dispatchers.IO) {
                Cat.entries.map { it to MediaSource.totalBytes(this@MainActivity, it) }
            }
            for ((cat, bytes) in sizes) {
                val index = tiles.indexOfFirst { it.cat == cat }
                if (index < 0) continue
                val row = b.categoryGrid.getChildAt(index) ?: continue
                row.findViewById<TextView>(R.id.size).text =
                    if (bytes > 0) Format.size(bytes) else ""
            }
        }
    }

    // ---- storage ----

    private fun loadStorage() {
        lifecycleScope.launch {
            val volumes = withContext(Dispatchers.IO) { Storage.volumes(this@MainActivity) }
            val internal = volumes.firstOrNull()
            if (internal != null) {
                b.internalSize.text = getString(
                    R.string.used_of, Format.size(internal.used), Format.size(internal.total)
                )
                b.internalSub.text = getString(
                    R.string.percent_used, (internal.fraction * 100).toInt()
                )
                b.internalBar.progress = (internal.fraction * 100).toInt()
            }
            val sd = volumes.getOrNull(1)
            if (sd != null) {
                b.sdRow.visibility = View.VISIBLE
                b.sdDivider.visibility = View.VISIBLE
                b.sdTitle.text = sd.label
                b.sdSize.text = getString(
                    R.string.used_of, Format.size(sd.used), Format.size(sd.total)
                )
                b.sdSub.text = getString(R.string.percent_used, (sd.fraction * 100).toInt())
                b.sdBar.progress = (sd.fraction * 100).toInt()
                b.sdRow.setOnClickListener { openFolder(sd.root) }
            } else {
                b.sdRow.visibility = View.GONE
                b.sdDivider.visibility = View.GONE
            }
        }
    }

    // ---- recents & favorites ----

    private fun loadRecents() {
        if (!Perms.hasAllFiles()) return
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) { Recents.load(this@MainActivity, 16) }
            recentAdapter.submit(items)
            b.recentSection.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun loadFavorites() {
        lifecycleScope.launch {
            val paths = Prefs.favorites(this@MainActivity).toList()
            val items = withContext(Dispatchers.IO) {
                paths.mapNotNull { path ->
                    val file = File(path)
                    if (!file.exists()) return@mapNotNull null
                    val isDir = file.isDirectory
                    Entry(
                        name = file.name,
                        path = file.absolutePath,
                        isDir = isDir,
                        size = if (isDir) 0L else file.length(),
                        modified = file.lastModified(),
                        mime = if (isDir) null else Format.mimeFor(file.name)
                    )
                }
            }
            favoriteAdapter.submit(items)
            b.favoritesSection.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun loadTrashCount() {
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                Trash.purgeOld(this@MainActivity)
                Trash.list(this@MainActivity).size
            }
            b.trashCount.text = when (count) {
                0 -> ""
                1 -> getString(R.string.one_item)
                else -> getString(R.string.items, count)
            }
        }
    }

    // ---- actions ----

    private fun open(entry: Entry) {
        if (entry.isDir) {
            openFolder(entry.file ?: return)
        } else if (entry.extension == "apk") {
            Actions.install(this, entry)
        } else {
            Actions.open(this, entry)
        }
    }

    private fun entryActions(entry: Entry) {
        val favorite = Prefs.favorites(this).contains(entry.path)
        val actions = ArrayList<Ui.Action>()
        if (!entry.isDir) {
            actions.add(Ui.Action(R.drawable.ic_file, getString(R.string.open_with)) { open(entry) })
        }
        actions.add(Ui.Action(R.drawable.ic_share, getString(R.string.share)) { Actions.share(this, listOf(entry)) })
        actions.add(
            Ui.Action(
                if (favorite) R.drawable.ic_star else R.drawable.ic_star_outline,
                getString(if (favorite) R.string.remove_from_favorites else R.string.add_to_favorites)
            ) {
                entry.path?.let { Prefs.toggleFavorite(this, it) }
                loadFavorites()
            }
        )
        actions.add(Ui.Action(R.drawable.ic_info, getString(R.string.details)) {
            Actions.details(this, entry, lifecycleScope)
        })
        Ui.sheet(this, entry.name, actions)
    }

    private fun openCategory(cat: Cat) {
        val intent = Intent(this, BrowserActivity::class.java).putExtra(BrowserActivity.EXTRA_CAT, cat.key)
        openBrowser(intent)
    }

    private fun browseRoot() {
        val root = Storage.volumes(this).firstOrNull()?.root
            ?: android.os.Environment.getExternalStorageDirectory()
        openFolder(root)
    }

    private fun openFolder(dir: File) {
        openBrowser(
            Intent(this, BrowserActivity::class.java).putExtra(BrowserActivity.EXTRA_PATH, dir.absolutePath)
        )
    }

    private fun openBrowser(intent: Intent) {
        if (!Perms.hasAllFiles()) {
            requestAllFiles()
            return
        }
        startActivity(intent)
    }

    private fun showMenu() {
        val hidden = Prefs.showHidden(this)
        val actions = ArrayList<Ui.Action>()
        actions.add(
            Ui.Action(
                if (hidden) R.drawable.ic_check else R.drawable.ic_close,
                getString(if (hidden) R.string.hide_hidden else R.string.show_hidden)
            ) {
                Prefs.setShowHidden(this, !hidden)
                Ui.toast(
                    this,
                    if (!hidden) R.string.show_hidden else R.string.hide_hidden
                )
            }
        )
        actions.add(Ui.Action(R.drawable.ic_info, getString(R.string.about)) { showAbout() })
        Ui.sheet(this, null, actions)
    }

    private fun showAbout() {
        val version = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "1.0"
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.app_name)
            .setMessage(
                getString(R.string.about_body) + "\n\n" + getString(R.string.version, version)
            )
            .setPositiveButton(R.string.ok, null)
            .show()
    }
}
