package app.mrm.fontlens.ui

import android.app.AlertDialog
import android.content.Context
import android.view.LayoutInflater
import android.widget.TextView
import app.mrm.fontlens.R
import app.mrm.fontlens.data.FontItem

/** Asks how to get rid of one font. The caller performs the chosen action. */
object DeleteFontDialog {

    fun show(
        context: Context,
        font: FontItem,
        onRemoveFromLibrary: () -> Unit,
        onDeletePermanently: () -> Unit
    ) {
        val name = font.meta.family.ifEmpty { font.displayName }
        // [context] is an Activity (already themed), so ?attr/ references in the layout resolve.
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_delete_font, null)
        view.findViewById<TextView>(R.id.tv_delete_font_name).also { it.text = name; Marquee.apply(it) }
        view.findViewById<TextView>(R.id.tv_delete_message).text = context.getString(R.string.delete_dialog_message)

        val dialog = AlertDialog.Builder(context).setView(view).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        view.findViewById<TextView>(R.id.btn_remove_library).setOnClickListener {
            dialog.dismiss(); onRemoveFromLibrary()
        }
        view.findViewById<TextView>(R.id.btn_delete_permanently).setOnClickListener {
            dialog.dismiss()
            AlertDialog.Builder(context)
                .setTitle(R.string.perm_delete_title)
                .setMessage(context.getString(R.string.perm_delete_message, name))
                .setPositiveButton(R.string.delete) { _, _ -> onDeletePermanently() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        dialog.show()
    }
}
