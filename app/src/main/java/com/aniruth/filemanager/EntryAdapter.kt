package com.aniruth.filemanager

import android.app.Activity
import android.graphics.Color
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class EntryAdapter(
    private val activity: Activity,
    private val scope: CoroutineScope
) : RecyclerView.Adapter<EntryAdapter.Holder>() {

    var grid: Boolean = Prefs.gridView(activity)

    private val entries = ArrayList<Entry>()
    val selected = LinkedHashSet<String>()

    var onOpen: (Entry) -> Unit = {}
    var onLongPress: (Entry) -> Unit = {}
    var selectionChanged: () -> Unit = {}

    val selectionActive: Boolean get() = selected.isNotEmpty()

    fun submit(list: List<Entry>) {
        entries.clear()
        entries.addAll(list)
        selected.retainAll(list.map { it.key }.toSet())
        notifyDataSetChanged()
        selectionChanged()
    }

    fun clearSelection() {
        if (selected.isEmpty()) return
        selected.clear()
        notifyDataSetChanged()
        selectionChanged()
    }

    fun selectAll() {
        entries.forEach { selected.add(it.key) }
        notifyDataSetChanged()
        selectionChanged()
    }

    fun selectedEntries(): List<Entry> = entries.filter { selected.contains(it.key) }

    fun toggle(entry: Entry) {
        if (!selected.remove(entry.key)) selected.add(entry.key)
        val index = entries.indexOf(entry)
        if (index >= 0) notifyItemChanged(index)
        selectionChanged()
    }

    fun update(entry: Entry, change: (Entry) -> Unit) {
        change(entry)
        val index = entries.indexOf(entry)
        if (index >= 0) notifyItemChanged(index)
    }

    fun entryAt(position: Int): Entry = entries[position]

    override fun getItemCount(): Int = entries.size

    override fun getItemViewType(position: Int): Int = if (grid) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val layout = if (viewType == 1) R.layout.item_entry_grid else R.layout.item_entry_list
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        return Holder(view, viewType == 1)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = bind(holder, entries[position])

    private fun bind(holder: Holder, entry: Entry) {
        holder.token?.set(true)
        val context = holder.itemView.context
        val isSelected = selected.contains(entry.key)
        holder.itemView.setBackgroundColor(
            if (isSelected) MaterialColors.getColor(
                holder.itemView, com.google.android.material.R.attr.colorSecondaryContainer
            ) else Color.TRANSPARENT
        )

        holder.name.text = entry.name
        holder.name.ellipsize = TextUtils.TruncateAt.MIDDLE

        if (holder.trailing != null) {
            holder.trailing.text = when {
                entry.isDir && entry.childCount == 1 -> context.getString(R.string.one_item)
                entry.isDir && entry.childCount > 1 -> context.getString(R.string.items, entry.childCount)
                entry.isDir -> ""
                else -> Format.size(entry.size)
            }
        }
        if (holder.sub != null) {
            val date = Format.date(entry.modified)
            val folder = if (!entry.isDir && entry.uri != null) {
                entry.parent?.takeIf { it.isNotEmpty() }
                    ?: context.getString(R.string.internal_storage)
            } else {
                null
            }
            holder.sub.text = if (folder.isNullOrEmpty()) date else "$date · $folder"
        }

        val showThumb = entry.kind == Format.Kind.IMAGE || entry.kind == Format.Kind.VIDEO
        val padding = if (holder.isGrid) context.dp(30) else context.dp(8)
        holder.icon.setPadding(padding, padding, padding, padding)
        holder.icon.setBackgroundResource(if (showThumb) R.drawable.bg_thumb else 0)
        holder.icon.setImageDrawable(null)

        if (showThumb) {
            val sizePx = if (holder.isGrid) context.dp(120) else context.dp(64)
            val cached = Thumbs.cached(entry.key, sizePx)
            if (cached != null) {
                holder.icon.setBackgroundResource(0)
                holder.icon.imageTintList = null
                holder.icon.setPadding(0, 0, 0, 0)
                holder.icon.setImageBitmap(cached)
            } else {
                Ui.tint(context, holder.icon, entry.kind)
                holder.icon.setImageResource(Ui.icon(entry.kind))
                holder.loadThumb(context, entry, sizePx, scope)
            }
        } else {
            Ui.tint(context, holder.icon, entry.kind)
            holder.icon.setImageResource(Ui.icon(entry.kind))
        }

        holder.itemView.setOnClickListener {
            if (selectionActive) toggle(entry) else onOpen(entry)
        }
        holder.itemView.setOnLongClickListener {
            onLongPress(entry)
            true
        }
    }

    class Holder(val itemView: View, val isGrid: Boolean) : RecyclerView.ViewHolder(itemView) {
        val icon: ImageView = itemView.findViewById(R.id.icon)
        val name: TextView = itemView.findViewById(R.id.name)
        val sub: TextView? = itemView.findViewById(R.id.sub)
        val trailing: TextView? = itemView.findViewById(R.id.trailing)
        var token: AtomicBoolean? = null

        fun loadThumb(
            context: android.content.Context,
            entry: Entry,
            sizePx: Int,
            scope: CoroutineScope
        ) {
            val cancel = AtomicBoolean(false)
            token = cancel
            scope.launch {
                val bitmap = Thumbs.load(context, entry, sizePx, cancel)
                if (bitmap != null && !cancel.get()) {
                    icon.background = null
                    icon.imageTintList = null
                    icon.setPadding(0, 0, 0, 0)
                    icon.setImageBitmap(bitmap)
                }
            }
        }
    }
}

/** Square tiles used for the Recent and Favorites strips. */
class TileAdapter(
    private val context: android.content.Context,
    private val scope: CoroutineScope
) : RecyclerView.Adapter<TileAdapter.Holder>() {

    private val entries = ArrayList<Entry>()
    var onOpen: (Entry) -> Unit = {}
    var onLongPress: (Entry) -> Unit = {}

    fun submit(list: List<Entry>) {
        entries.clear()
        entries.addAll(list)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = entries.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_tile, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val entry = entries[position]
        val cancel = AtomicBoolean(false)
        holder.token?.set(true)
        holder.token = cancel
        holder.name.text = entry.name
        holder.fallback.visibility = View.VISIBLE
        holder.fallback.setImageResource(Ui.icon(entry.kind))
        Ui.tint(context, holder.fallback, entry.kind)
        holder.thumb.setImageDrawable(null)
        scope.launch {
            val sizePx = context.dp(140)
            val bitmap = Thumbs.load(context, entry, sizePx, cancel)
            if (bitmap != null && !cancel.get()) {
                holder.thumb.setImageBitmap(bitmap)
                holder.fallback.visibility = View.GONE
            }
        }
        holder.itemView.setOnClickListener { onOpen(entry) }
        holder.itemView.setOnLongClickListener {
            onLongPress(entry)
            true
        }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val thumb: ImageView = view.findViewById(R.id.thumb)
        val fallback: ImageView = view.findViewById(R.id.fallback)
        val name: TextView = view.findViewById(R.id.name)
        var token: AtomicBoolean? = null
    }
}
