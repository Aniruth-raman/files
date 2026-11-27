package com.aniruth.filemanager

import android.content.Context
import android.content.res.ColorStateList
import android.text.InputType
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object Ui {

    fun icon(kind: Format.Kind): Int = when (kind) {
        Format.Kind.FOLDER -> R.drawable.ic_folder
        Format.Kind.IMAGE -> R.drawable.ic_image
        Format.Kind.VIDEO -> R.drawable.ic_video
        Format.Kind.AUDIO -> R.drawable.ic_audio
        Format.Kind.DOC -> R.drawable.ic_doc
        Format.Kind.APK -> R.drawable.ic_apk
        Format.Kind.ARCHIVE -> R.drawable.ic_archive
        Format.Kind.OTHER -> R.drawable.ic_file
    }

    fun color(kind: Format.Kind): Int = when (kind) {
        Format.Kind.FOLDER -> R.color.folder
        Format.Kind.IMAGE -> R.color.kind_image
        Format.Kind.VIDEO -> R.color.kind_video
        Format.Kind.AUDIO -> R.color.kind_audio
        Format.Kind.DOC -> R.color.kind_doc
        Format.Kind.APK -> R.color.kind_apk
        Format.Kind.ARCHIVE -> R.color.kind_archive
        Format.Kind.OTHER -> R.color.kind_other
    }

    fun tint(context: Context, view: ImageView, kind: Format.Kind) {
        view.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, color(kind)))
    }

    fun toast(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun toast(context: Context, messageRes: Int) {
        Toast.makeText(context, messageRes, Toast.LENGTH_SHORT).show()
    }

    /** Keeps content clear of the status bar, navigation bar and cutout. */
    fun applyInsets(view: View) {
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    class Action(val icon: Int, val label: String, val run: () -> Unit)

    fun sheet(context: Context, title: String?, actions: List<Action>) {
        if (actions.isEmpty()) return
        val dialog = BottomSheetDialog(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, context.dp(16))
        }
        if (title != null) {
            root.addView(TextView(context).apply {
                text = title
                textSize = 16f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                setPadding(context.dp(24), context.dp(20), context.dp(24), context.dp(12))
            })
        }
        val inflater = LayoutInflater.from(context)
        for (action in actions) {
            val row = inflater.inflate(R.layout.item_sheet_action, root, false)
            row.findViewById<ImageView>(R.id.icon).setImageResource(action.icon)
            row.findViewById<TextView>(R.id.label).text = action.label
            row.setOnClickListener {
                dialog.dismiss()
                action.run()
            }
            root.addView(row)
        }
        dialog.setContentView(root)
        dialog.show()
    }

    /**
     * Text prompt that stays open while [onValue] rejects the entry, so a name clash can be
     * reported inline instead of losing what was typed.
     */
    fun prompt(
        context: Context,
        title: String,
        hint: String,
        initial: String,
        selectBaseName: Boolean = false,
        onValue: (String) -> Boolean
    ) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_input, null, false)
        val input = view.findViewById<EditText>(R.id.input)
        input.hint = hint
        input.inputType = InputType.TYPE_CLASS_TEXT
        input.setText(initial)
        if (selectBaseName) {
            val dot = initial.lastIndexOf('.')
            val end = if (dot > 0) dot else initial.length
            input.post { input.setSelection(0, end) }
        } else {
            input.post { input.setSelection(initial.length) }
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(view)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (onValue(input.text?.toString()?.trim().orEmpty())) dialog.dismiss()
            }
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    fun confirm(
        context: Context,
        title: String,
        message: String,
        positive: String,
        onConfirm: () -> Unit
    ) {
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(positive) { _, _ -> onConfirm() }
            .show()
    }

    /** Blocking-style progress for long file operations, safe to update from any thread. */
    class Busy(context: Context) {
        private val label = TextView(context).apply {
            textSize = 14f
            setPadding(0, context.dp(18), 0, 0)
        }
        private val dialog: AlertDialog

        init {
            val layout = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(context.dp(28), context.dp(24), context.dp(28), context.dp(4))
            }
            val bar = android.widget.ProgressBar(context).apply {
                layoutParams = LinearLayout.LayoutParams(context.dp(34), context.dp(34)).apply {
                    gravity = android.view.Gravity.CENTER_HORIZONTAL
                }
            }
            layout.addView(bar)
            layout.addView(label)
            dialog = MaterialAlertDialogBuilder(context)
                .setView(layout)
                .setCancelable(false)
                .create()
        }

        fun show(message: String) {
            label.text = message
            runCatching { dialog.show() }
        }

        fun update(message: String) {
            label.post { label.text = message }
        }

        fun dismiss() {
            runCatching { if (dialog.isShowing) dialog.dismiss() }
        }
    }
}

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

fun Context.colorOf(res: Int): Int = ContextCompat.getColor(this, res)
