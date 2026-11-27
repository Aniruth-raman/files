package com.aniruth.filemanager

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

object Actions {

    fun uriFor(context: Context, entry: Entry): Uri? {
        val file = entry.file
        return if (file != null && file.exists()) {
            runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            }.getOrElse { entry.uri }
        } else {
            entry.uri
        }
    }

    fun open(activity: Activity, entry: Entry) {
        if (entry.isDir) return
        val uri = uriFor(activity, entry) ?: return
        val mime = entry.mime ?: Format.mimeFor(entry.name)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Ui.toast(activity, R.string.no_app)
        } catch (e: SecurityException) {
            Ui.toast(activity, R.string.no_app)
        }
    }

    fun share(activity: Activity, entries: List<Entry>) {
        val uris = ArrayList<Uri>()
        for (entry in entries) {
            uriFor(activity, entry)?.let { uris.add(it) }
        }
        if (uris.isEmpty()) return
        val mime = if (entries.size == 1) {
            entries.first().mime ?: Format.mimeFor(entries.first().name)
        } else {
            "*/*"
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            activity.startActivity(Intent.createChooser(intent, activity.getString(R.string.share)))
        } catch (e: ActivityNotFoundException) {
            Ui.toast(activity, R.string.no_app)
        }
    }

    fun install(activity: Activity, entry: Entry) {
        if (!Perms.canInstallPackages(activity)) {
            MaterialAlertDialogBuilder(activity)
                .setMessage(R.string.install_blocked)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok) { _, _ ->
                    runCatching { activity.startActivity(Perms.installPackagesIntent(activity)) }
                }
                .show()
            return
        }
        open(activity, entry)
    }

    fun details(activity: Activity, entry: Entry, scope: CoroutineScope) {
        val file = entry.file
        val dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.working)
            .setCancelable(false)
            .show()
        scope.launch {
            val facts = withContext(Dispatchers.IO) {
                var size = entry.size
                var count = -1
                if (entry.isDir && file != null) {
                    size = Fs.size(file)
                    count = Fs.itemCount(file)
                }
                size to count
            }
            dialog.dismiss()
            val builder = MaterialAlertDialogBuilder(activity)
                .setTitle(entry.name)
                .setPositiveButton(R.string.ok, null)
            val lines = StringBuilder()
            lines.append(activity.getString(R.string.size)).append(": ")
                .append(Format.size(facts.first))
            if (facts.second >= 0) {
                lines.append('\n').append(activity.getString(R.string.contains_items, facts.second))
            }
            lines.append('\n').append(activity.getString(R.string.modified)).append(": ")
                .append(Format.date(entry.modified))
            entry.path?.let {
                lines.append('\n').append(activity.getString(R.string.path)).append(": ").append(it)
            }
            builder.setMessage(lines.toString())
            builder.show()
        }
    }
}
