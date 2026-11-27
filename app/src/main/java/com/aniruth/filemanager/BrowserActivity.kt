package com.aniruth.filemanager

import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.aniruth.filemanager.databinding.ActivityBrowserBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class BrowserActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_CAT = "cat"
        const val EXTRA_RECENT = "recent"
        const val EXTRA_SEARCH = "search"
        const val EXTRA_PICK = "pick"
        const val EXTRA_PICK_MOVE = "pick_move"
        const val EXTRA_RESULT_PATH = "result_path"
    }

    private lateinit var b: ActivityBrowserBinding
    private lateinit var adapter: EntryAdapter

    private var source: Source? = null
    private var baseSource: Source? = null
    private var allItems: List<Entry> = emptyList()

    private var dirMode = false
    private var currentDir: File? = null
    private var rootDir: File? = null

    private var sortMode = Sort.NAME_ASC
    private var pickMode = false
    private var pickMove = false

    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var searchView: SearchView? = null
    private var searching = false
    private var searchQuery = ""

    private var busy: Ui.Busy? = null
    private var pendingTransfer: List<Entry>? = null
    private var pendingMove = false

    private var emptyText: String = ""

    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val destination = result.data?.getStringExtra(EXTRA_RESULT_PATH) ?: return@registerForActivityResult
            val entries = pendingTransfer ?: return@registerForActivityResult
            pendingTransfer = null
            transfer(entries, File(destination), pendingMove)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityBrowserBinding.inflate(layoutInflater)
        setContentView(b.root)
        Ui.applyInsets(b.root)

        pickMode = intent.getBooleanExtra(EXTRA_PICK, false)
        pickMove = intent.getBooleanExtra(EXTRA_PICK_MOVE, false)
        adapter = EntryAdapter(this, lifecycleScope)
        b.list.adapter = adapter
        applyLayoutManager()

        adapter.onOpen = { entry -> openEntry(entry) }
        adapter.onLongPress = { entry ->
            if (!adapter.selected.contains(entry.key)) adapter.toggle(entry)
            showActions()
        }
        adapter.selectionChanged = { updateSelectionBar() }

        b.toolbar.setNavigationOnClickListener { finish() }
        b.toolbar.inflateMenu(R.menu.browser)
        b.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_select_all -> {
                    adapter.selectAll(); true
                }
                R.id.action_hidden -> {
                    Prefs.setShowHidden(this, !Prefs.showHidden(this))
                    syncHiddenItem()
                    refreshSource()
                    true
                }
                else -> false
            }
        }
        syncHiddenItem()
        setupSearch()

        b.sortButton.setOnClickListener { showSortSheet() }
        b.btnViewToggle.setOnClickListener { toggleView() }
        b.breadcrumb.setOnClickListener { showBreadcrumbs() }
        b.fab.setOnClickListener { if (pickMode) confirmPick() else createFolder() }
        b.selClose.setOnClickListener { adapter.clearSelection() }
        b.selShare.setOnClickListener { shareSelection() }
        b.selDelete.setOnClickListener { deleteSelection() }
        b.selMore.setOnClickListener { showActions() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    adapter.selectionActive -> adapter.clearSelection()
                    dirMode && currentDir != null && rootDir != null && currentDir != rootDir ->
                        currentDir?.parentFile?.let { navigateTo(it) }
                    else -> finish()
                }
            }
        })

        resolveSource()
        updateChrome()
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) load()
    }

    override fun onDestroy() {
        busy?.dismiss()
        super.onDestroy()
    }

    // ---- source setup ----

    private fun resolveSource() {
        val catKey = intent.getStringExtra(EXTRA_CAT)
        val path = intent.getStringExtra(EXTRA_PATH)
        val cat = Cat.from(catKey)
        when {
            cat != null -> baseSource = MediaSource(this, cat)
            intent.getBooleanExtra(EXTRA_RECENT, false) -> baseSource = RecentSource(this)
            else -> {
                dirMode = true
                val start = File(path ?: Environment.getExternalStorageDirectory().absolutePath)
                currentDir = start
                rootDir = volumeRootOf(start)
                baseSource = DirSource(start, Prefs.showHidden(this))
            }
        }
        source = baseSource
        sortMode = if (dirMode) Prefs.sort(this) else Prefs.sortCategory(this)
    }

    private fun volumeRootOf(dir: File): File {
        val internal = Environment.getExternalStorageDirectory()
        var f = dir
        while (f.parentFile != null) {
            val parent = f.parentFile ?: break
            if (f == internal || parent.absolutePath == "/storage") return f
            f = parent
        }
        return f
    }

    private fun refreshSource() {
        source = if (dirMode && currentDir != null) {
            DirSource(currentDir!!, Prefs.showHidden(this))
        } else {
            baseSource
        }
        load()
    }

    // ---- chrome ----

    private fun updateChrome() {
        b.toolbar.title = toolbarTitle()
        b.breadcrumb.visibility = if (dirMode) View.VISIBLE else View.GONE
        b.crumbText.text = breadcrumbText()
        b.fab.visibility = when {
            pickMode -> View.VISIBLE
            dirMode -> View.VISIBLE
            else -> View.GONE
        }
        if (pickMode) {
            b.fab.text = getString(if (pickMove) R.string.move_here else R.string.copy_here)
        } else {
            b.fab.text = getString(R.string.new_folder)
        }
        updateSelectionBar()
    }

    private fun toolbarTitle(): String {
        if (pickMode) return getString(R.string.choose_destination)
        if (searching) return getString(R.string.search)
        if (!dirMode) return source?.title ?: getString(R.string.app_name)
        val dir = currentDir ?: return getString(R.string.app_name)
        return if (dir == rootDir) rootLabel() else dir.name
    }

    private fun rootLabel(): String {
        val root = rootDir ?: return getString(R.string.app_name)
        return if (root == Environment.getExternalStorageDirectory()) {
            getString(R.string.internal_storage)
        } else {
            root.name
        }
    }

    private fun updateSelectionBar() {
        val active = adapter.selectionActive
        b.topBar.visibility = if (active) View.GONE else View.VISIBLE
        b.selectionBar.visibility = if (active) View.VISIBLE else View.GONE
        val count = adapter.selected.size
        b.selCount.text = if (count == 1) {
            getString(R.string.one_selected)
        } else {
            getString(R.string.selected_count, count)
        }
        b.fab.visibility = if (active) View.GONE else if (pickMode || dirMode) View.VISIBLE else View.GONE
    }

    private fun syncHiddenItem() {
        b.toolbar.menu.findItem(R.id.action_hidden)?.isChecked = Prefs.showHidden(this)
    }

    private fun breadcrumbText(): String {
        val dir = currentDir ?: return ""
        val root = rootDir ?: return dir.name
        val rootLabel = rootLabel()
        val tail = dir.absolutePath.removePrefix(root.absolutePath).trim('/')
        return if (tail.isEmpty()) rootLabel else rootLabel + " / " + tail.replace('/', ' ')
    }

    private fun showBreadcrumbs() {
        val dir = currentDir ?: return
        val root = rootDir ?: return
        val chain = ArrayList<File>()
        var f: File? = dir
        while (f != null) {
            chain.add(f)
            if (f == root) break
            f = f.parentFile
        }
        chain.reverse()
        val actions = chain.map { folder ->
            Ui.Action(
                R.drawable.ic_folder,
                if (folder == root && root == Environment.getExternalStorageDirectory()) {
                    getString(R.string.internal_storage)
                } else {
                    folder.name
                }
            ) { navigateTo(folder) }
        }
        Ui.sheet(this, getString(R.string.path), actions)
    }

    private fun applyLayoutManager() {
        b.list.layoutManager = if (adapter.grid) {
            GridLayoutManager(this, gridSpan())
        } else {
            LinearLayoutManager(this)
        }
        b.btnViewToggle.setImageResource(if (adapter.grid) R.drawable.ic_list else R.drawable.ic_grid)
        b.btnViewToggle.contentDescription =
            getString(if (adapter.grid) R.string.view_list else R.string.view_grid)
    }

    private fun gridSpan(): Int =
        (resources.displayMetrics.widthPixels / dp(112)).coerceIn(3, 6)

    private fun toggleView() {
        val grid = !adapter.grid
        Prefs.setGridView(this, grid)
        adapter.grid = grid
        applyLayoutManager()
        adapter.notifyDataSetChanged()
        b.btnViewToggle.setImageResource(if (grid) R.drawable.ic_list else R.drawable.ic_grid)
        b.btnViewToggle.contentDescription =
            getString(if (grid) R.string.view_list else R.string.view_grid)
        b.list.scrollToPosition(0)
    }

    // ---- loading ----

    private fun navigateTo(dir: File) {
        currentDir = dir
        adapter.clearSelection()
        source = DirSource(dir, Prefs.showHidden(this))
        searching = false
        updateChrome()
        load()
    }

    private fun load() {
        val current = source ?: return
        loadJob?.cancel()
        if (adapter.itemCount == 0) b.progress.visibility = View.VISIBLE
        b.empty.visibility = View.GONE
        loadJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { current.load() }
            }
            b.progress.visibility = View.GONE
            allItems = result.getOrDefault(emptyList())
            emptyText = if (result.isFailure) {
                getString(R.string.cannot_read_folder)
            } else if (searching) {
                getString(R.string.no_matches, searchQuery)
            } else {
                getString(R.string.nothing_here)
            }
            applySort()
            b.empty.visibility = if (allItems.isEmpty()) View.VISIBLE else View.GONE
            b.emptyText.text = emptyText
            updateChrome()
        }
    }

    private fun applySort() {
        adapter.submit(Sort.apply(allItems, sortMode))
        b.sortLabel.text = Sort.label(sortMode)
        b.sortArrow.rotation = if (Sort.descending(sortMode)) 180f else 0f
        b.list.scrollToPosition(0)
    }

    // ---- search ----

    private fun setupSearch() {
        val item = b.toolbar.menu.findItem(R.id.action_search) ?: return
        val view = item.actionView as? SearchView ?: return
        searchView = view
        view.queryHint = getString(R.string.search_hint)
        view.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                query?.let { beginSearch(it) }
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                searchJob?.cancel()
                val text = newText?.trim().orEmpty()
                if (text.isEmpty()) {
                    endSearch()
                } else {
                    searchJob = lifecycleScope.launch {
                        delay(320)
                        beginSearch(text)
                    }
                }
                return true
            }
        })
        if (intent.getBooleanExtra(EXTRA_SEARCH, false)) {
            item.expandActionView()
            view.requestFocus()
        }
    }

    private fun beginSearch(query: String) {
        if (query.isBlank()) return
        searching = true
        searchQuery = query
        source = SearchSource(this, query)
        updateChrome()
        load()
    }

    private fun endSearch() {
        if (!searching) return
        searching = false
        searchQuery = ""
        source = if (dirMode && currentDir != null) {
            DirSource(currentDir!!, Prefs.showHidden(this))
        } else {
            baseSource
        }
        updateChrome()
        load()
    }

    // ---- sorting ----

    private fun showSortSheet() {
        val options = listOf(
            Sort.NAME_ASC to R.string.sort_name,
            Sort.NAME_DESC to R.string.sort_z_to_a,
            Sort.DATE_DESC to R.string.sort_newest,
            Sort.DATE_ASC to R.string.sort_oldest,
            Sort.SIZE_DESC to R.string.sort_largest,
            Sort.SIZE_ASC to R.string.sort_smallest,
            Sort.TYPE_ASC to R.string.sort_type
        )
        Ui.sheet(
            this,
            getString(R.string.sort_by),
            options.map { (mode, label) ->
                Ui.Action(if (mode == sortMode) R.drawable.ic_check else R.drawable.ic_sort, getString(label)) {
                    sortMode = mode
                    if (dirMode) Prefs.setSort(this, mode) else Prefs.setSortCategory(this, mode)
                    applySort()
                }
            }
        )
    }

    // ---- opening ----

    private fun openEntry(entry: Entry) {
        if (entry.isDir) {
            entry.file?.let { navigateTo(it) }
            return
        }
        if (pickMode) return
        if (entry.extension == "apk") {
            Actions.install(this, entry)
        } else {
            Actions.open(this, entry)
        }
    }

    // ---- actions ----

    private fun showActions() {
        val entries = adapter.selectedEntries()
        if (entries.isEmpty()) return
        val single = entries.singleOrNull()
        val actions = ArrayList<Ui.Action>()

        if (single != null && !single.isDir) {
            actions.add(Ui.Action(R.drawable.ic_file, getString(R.string.open_with)) { openEntry(single) })
        }
        actions.add(Ui.Action(R.drawable.ic_share, getString(R.string.share)) {
            Actions.share(this, entries)
        })
        actions.add(Ui.Action(R.drawable.ic_copy, getString(R.string.copy)) {
            startPicker(entries, move = false)
        })
        actions.add(Ui.Action(R.drawable.ic_move, getString(R.string.move)) {
            startPicker(entries, move = true)
        })
        if (single != null) {
            actions.add(Ui.Action(R.drawable.ic_rename, getString(R.string.rename)) {
                rename(single)
            })
        }
        actions.add(Ui.Action(R.drawable.ic_trash, getString(R.string.delete)) {
            delete(entries)
        })
        if (dirMode) {
            actions.add(Ui.Action(R.drawable.ic_zip, getString(R.string.compress)) {
                compress(entries)
            })
        }
        if (single != null && single.isArchive) {
            actions.add(Ui.Action(R.drawable.ic_archive, getString(R.string.extract_here)) {
                extract(single)
            })
        }
        if (single != null && single.path != null) {
            val favoritePath = single.path
            val favorite = Prefs.favorites(this).contains(favoritePath)
            actions.add(
                Ui.Action(
                    if (favorite) R.drawable.ic_star else R.drawable.ic_star_outline,
                    getString(if (favorite) R.string.remove_from_favorites else R.string.add_to_favorites)
                ) {
                    favoritePath?.let { Prefs.toggleFavorite(this, it) }
                }
            )
        }
        if (single != null) {
            actions.add(Ui.Action(R.drawable.ic_info, getString(R.string.details)) {
                Actions.details(this, single, lifecycleScope)
            })
        }
        if (adapter.selected.size < adapter.itemCount) {
            actions.add(Ui.Action(R.drawable.ic_check, getString(R.string.select_all)) {
                adapter.selectAll()
            })
        }
        Ui.sheet(this, if (single != null) single.name else getString(R.string.selected_count, entries.size), actions)
    }

    private fun shareSelection() {
        val entries = adapter.selectedEntries()
        if (entries.isEmpty()) return
        Actions.share(this, entries)
        adapter.clearSelection()
    }

    private fun deleteSelection() {
        val entries = adapter.selectedEntries()
        if (entries.isEmpty()) return
        delete(entries)
    }

    private fun startPicker(entries: List<Entry>, move: Boolean) {
        pendingTransfer = entries
        pendingMove = move
        val intent = Intent(this, BrowserActivity::class.java).apply {
            putExtra(EXTRA_PATH, (currentDir ?: Environment.getExternalStorageDirectory()).absolutePath)
            putExtra(EXTRA_PICK, true)
            putExtra(EXTRA_PICK_MOVE, move)
        }
        adapter.clearSelection()
        runCatching { pickLauncher.launch(intent) }
    }

    private fun confirmPick() {
        val dir = currentDir ?: return
        setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT_PATH, dir.absolutePath))
        finish()
    }

    // ---- mutations ----

    private fun runBusy(message: String, block: suspend (Ui.Busy) -> Unit) {
        busy?.dismiss()
        val handle = Ui.Busy(this)
        busy = handle
        handle.show(message)
        lifecycleScope.launch {
            try {
                block(handle)
            } catch (t: Throwable) {
                Ui.toast(this@BrowserActivity, t.message ?: getString(R.string.operation_failed))
            } finally {
                handle.dismiss()
                if (busy === handle) busy = null
            }
        }
    }

    private fun createFolder() {
        val dir = currentDir ?: return
        Ui.prompt(
            this,
            getString(R.string.new_folder),
            getString(R.string.folder_name),
            "",
            onValue = { name ->
                if (name.isEmpty()) {
                    Ui.toast(this, R.string.enter_name)
                    false
                } else if (File(dir, Fs.sanitize(name)).exists()) {
                    Ui.toast(this, R.string.already_exists)
                    false
                } else {
                    runBusy(getString(R.string.working)) {
                        val created = withContext(Dispatchers.IO) {
                            runCatching { Fs.createFolder(dir, name); true }.getOrDefault(false)
                        }
                        if (!created) Ui.toast(this@BrowserActivity, R.string.operation_failed)
                        load()
                    }
                    true
                }
            }
        )
    }

    private fun rename(entry: Entry) {
        val file = entry.file ?: return
        Ui.prompt(
            this,
            getString(R.string.rename),
            file.name,
            file.name,
            selectBaseName = true,
            onValue = { name ->
                when {
                    name.isEmpty() -> {
                        Ui.toast(this, R.string.enter_name); false
                    }
                    name == file.name -> true
                    File(file.parentFile, Fs.sanitize(name)).exists() -> {
                        Ui.toast(this, R.string.already_exists); false
                    }
                    else -> {
                        runBusy(getString(R.string.working)) {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { Fs.rename(file, name); true }.getOrDefault(false)
                            }
                            if (!ok) Ui.toast(this@BrowserActivity, R.string.operation_failed)
                            load()
                        }
                        true
                    }
                }
            }
        )
    }

    private fun delete(entries: List<Entry>) {
        val label = if (entries.size == 1) {
            entries[0].name
        } else {
            getString(R.string.items, entries.size)
        }
        Ui.confirm(
            this,
            getString(R.string.delete),
            getString(R.string.delete_message, label),
            getString(R.string.delete)
        ) {
            adapter.clearSelection()
            runBusy(getString(R.string.working)) { handle ->
                val failures = withContext(Dispatchers.IO) {
                    var failed = 0
                    for (entry in entries) {
                        handle.update(
                            getString(R.string.deleting_item, entry.name)
                        )
                        val file = entry.file
                        val ok = when {
                            file != null && file.exists() -> Trash.put(this@BrowserActivity, file)
                            entry.uri != null -> runCatching {
                                contentResolver.delete(entry.uri, null, null) > 0
                            }.getOrDefault(false)
                            else -> false
                        }
                        if (!ok) failed++
                    }
                    failed
                }
                if (failures > 0) Ui.toast(this@BrowserActivity, R.string.operation_failed)
                load()
            }
        }
    }

    private fun transfer(entries: List<Entry>, destination: File, move: Boolean) {
        val files = entries.mapNotNull { it.file }.filter { it.exists() }
        if (files.isEmpty()) {
            Ui.toast(this, R.string.operation_failed)
            return
        }
        val invalid = files.any { src ->
            destination == src || destination.absolutePath.startsWith(src.absolutePath + File.separator)
        }
        if (invalid) {
            Ui.toast(this, R.string.cannot_paste_here)
            return
        }
        runBusy(getString(R.string.working)) { handle ->
            val failures = withContext(Dispatchers.IO) {
                var failed = 0
                for (src in files) {
                    handle.update(
                        getString(
                            if (move) R.string.moving_item else R.string.copying_item,
                            src.name
                        )
                    )
                    val ok = runCatching {
                        if (move) Fs.move(src, destination) else Fs.copy(src, destination)
                        true
                    }.getOrDefault(false)
                    if (!ok) failed++
                }
                failed
            }
            if (failures > 0) Ui.toast(this@BrowserActivity, R.string.operation_failed)
            Ui.toast(this@BrowserActivity, if (move) R.string.moved else R.string.copied)
            load()
        }
    }

    private fun compress(entries: List<Entry>) {
        val dir = currentDir ?: return
        val files = entries.mapNotNull { it.file }.filter { it.exists() }
        if (files.isEmpty()) return
        val suggested = if (files.size == 1) Format.baseName(files[0].name) else "Archive"
        Ui.prompt(
            this,
            getString(R.string.compress),
            getString(R.string.compress),
            suggested,
            onValue = { name ->
                if (name.isEmpty()) {
                    Ui.toast(this, R.string.enter_name); false
                } else {
                    val target = Fs.uniqueTarget(dir, "$name.zip")
                    adapter.clearSelection()
                    runBusy(getString(R.string.working)) { handle ->
                        try {
                            withContext(Dispatchers.IO) {
                                Fs.zip(files, target) { item ->
                                    handle.update(getString(R.string.compressing_item, item))
                                }
                            }
                        } catch (t: Throwable) {
                            target.delete()
                            throw t
                        }
                        load()
                    }
                    true
                }
            }
        )
    }

    private fun extract(entry: Entry) {
        val dir = entry.file?.parentFile ?: currentDir ?: return
        val file = entry.file ?: return
        val target = Fs.uniqueTarget(dir, Format.baseName(file.name))
        adapter.clearSelection()
        runBusy(getString(R.string.working)) { handle ->
            try {
                withContext(Dispatchers.IO) {
                    Fs.unzip(file, target) { item ->
                        handle.update(getString(R.string.extracting_item, item))
                    }
                }
            } catch (t: Throwable) {
                target.delete()
                throw t
            }
            load()
        }
    }
}
