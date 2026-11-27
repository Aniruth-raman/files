package com.aniruth.filemanager

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val NAME = "files"

    @Volatile
    private var prefs: SharedPreferences? = null

    fun get(context: Context): SharedPreferences =
        prefs ?: synchronized(this) {
            prefs ?: context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
                .also { prefs = it }
        }

    fun showHidden(context: Context): Boolean = get(context).getBoolean("hidden", false)

    fun setShowHidden(context: Context, value: Boolean) =
        get(context).edit().putBoolean("hidden", value).apply()

    fun gridView(context: Context): Boolean = get(context).getBoolean("grid", false)

    fun setGridView(context: Context, value: Boolean) =
        get(context).edit().putBoolean("grid", value).apply()

    fun sort(context: Context): Int = get(context).getInt("sort", Sort.NAME_ASC)

    fun setSort(context: Context, value: Int) = get(context).edit().putInt("sort", value).apply()

    fun sortCategory(context: Context): Int = get(context).getInt("sort_cat", Sort.DATE_DESC)

    fun setSortCategory(context: Context, value: Int) =
        get(context).edit().putInt("sort_cat", value).apply()

    fun favorites(context: Context): MutableSet<String> =
        HashSet(get(context).getStringSet("favorites", emptySet()) ?: emptySet())

    fun toggleFavorite(context: Context, path: String): Boolean {
        val current = favorites(context)
        val added = if (current.contains(path)) {
            current.remove(path); false
        } else {
            current.add(path); true
        }
        get(context).edit().putStringSet("favorites", current).apply()
        return added
    }

    fun recent(context: Context): List<String> =
        get(context).getStringSet("recent", emptySet())?.toList() ?: emptyList()

    fun addRecent(context: Context, path: String) {
        val list = ArrayList(recent(context))
        list.remove(path)
        list.add(0, path)
        while (list.size > 20) list.removeAt(list.lastIndex)
        get(context).edit().putStringSet("recent", HashSet(list)).apply()
    }
}

object Sort {
    const val NAME_ASC = 0
    const val NAME_DESC = 1
    const val DATE_DESC = 2
    const val DATE_ASC = 3
    const val SIZE_DESC = 4
    const val SIZE_ASC = 5
    const val TYPE_ASC = 6

    fun label(mode: Int): String = when (mode) {
        NAME_ASC -> "Name"
        NAME_DESC -> "Name"
        DATE_DESC -> "Newest"
        DATE_ASC -> "Oldest"
        SIZE_DESC -> "Largest"
        SIZE_ASC -> "Smallest"
        else -> "Type"
    }

    fun descending(mode: Int): Boolean =
        mode == NAME_DESC || mode == DATE_DESC || mode == SIZE_DESC

    fun apply(entries: List<Entry>, mode: Int): List<Entry> {
        val byName = Comparator<Entry> { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) }
        val comparator: Comparator<Entry> = when (mode) {
            NAME_DESC -> byName.reversed()
            DATE_ASC -> compareBy { it.modified }
            DATE_DESC -> compareByDescending { it.modified }
            SIZE_ASC -> compareBy { it.size }
            SIZE_DESC -> compareByDescending { it.size }
            TYPE_ASC -> compareBy<Entry> { it.extension }.then(byName)
            else -> byName
        }
        val folders = entries.filter { it.isDir }.sortedWith(comparator)
        val files = entries.filter { !it.isDir }.sortedWith(comparator)
        return folders + files
    }
}
