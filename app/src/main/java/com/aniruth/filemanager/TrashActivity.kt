package com.aniruth.filemanager

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aniruth.filemanager.databinding.ActivityTrashBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TrashActivity : AppCompatActivity() {

    private lateinit var b: ActivityTrashBinding
    private lateinit var adapter: TrashAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityTrashBinding.inflate(layoutInflater)
        setContentView(b.root)
        Ui.applyInsets(b.root)

        adapter = TrashAdapter()
        b.list.layoutManager = LinearLayoutManager(this)
        b.list.adapter = adapter

        b.toolbar.setNavigationOnClickListener { finish() }
        b.toolbar.inflateMenu(R.menu.trash)
        b.toolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.action_empty) {
                emptyTrash()
                true
            } else {
                false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                Trash.purgeOld(this@TrashActivity)
                Trash.list(this@TrashActivity)
            }
            adapter.submit(items)
            b.empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            b.toolbar.menu.findItem(R.id.action_empty)?.isVisible = items.isNotEmpty()
        }
    }

    private fun emptyTrash() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.empty_trash)
            .setMessage(R.string.empty_trash_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) { Trash.empty(this@TrashActivity) }
                    onResume()
                }
            }
            .show()
    }

    private fun itemActions(item: Trash.Item) {
        Ui.sheet(
            this,
            item.name,
            listOf(
                Ui.Action(R.drawable.ic_check, getString(R.string.restore)) { restore(item) },
                Ui.Action(R.drawable.ic_trash, getString(R.string.delete_permanent)) { remove(item) }
            )
        )
    }

    private fun restore(item: Trash.Item) {
        lifecycleScope.launch {
            val restored = withContext(Dispatchers.IO) { Trash.restore(this@TrashActivity, item) }
            if (restored == null) {
                Ui.toast(this@TrashActivity, R.string.operation_failed)
            } else {
                Ui.toast(this@TrashActivity, getString(R.string.restored))
            }
            onResume()
        }
    }

    private fun remove(item: Trash.Item) {
        Ui.confirm(
            this,
            getString(R.string.delete_permanent),
            getString(R.string.delete_permanent_message, item.name),
            getString(R.string.delete)
        ) {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { Trash.delete(item) }
                onResume()
            }
        }
    }

    private inner class TrashAdapter : RecyclerView.Adapter<TrashAdapter.Holder>() {

        private val items = ArrayList<Trash.Item>()

        fun submit(list: List<Trash.Item>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_entry_list, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.name.text = item.name
            holder.sub.text = Format.relativeTime(item.time)
            holder.trailing.text = ""
            holder.icon.setImageResource(if (item.isDir) R.drawable.ic_folder else R.drawable.ic_file)
            holder.icon.setPadding(dp(8), dp(8), dp(8), dp(8))
            Ui.tint(
                this@TrashActivity,
                holder.icon,
                if (item.isDir) Format.Kind.FOLDER else Format.Kind.OTHER
            )
            holder.itemView.setOnClickListener { itemActions(item) }
        }

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val icon: ImageView = view.findViewById(R.id.icon)
            val name: TextView = view.findViewById(R.id.name)
            val sub: TextView = view.findViewById(R.id.sub)
            val trailing: TextView = view.findViewById(R.id.trailing)
        }
    }
}
