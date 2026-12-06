package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.techgorb.iptv.nativeapp.data.ChannelCustomizations
import com.techgorb.iptv.nativeapp.data.MediaEntry

/** Rename / number dialogs for one channel (long-press a channel in Live TV). */
object ChannelEdit {
    private fun field(context: Context, value: String, numeric: Boolean): Pair<FrameLayout, EditText> {
        val edit = EditText(context).apply {
            setText(value); setSelection(value.length)
            setSingleLine()
            inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val frame = FrameLayout(context).apply {
            val pad = MobileUi.dp(context, 20)
            setPadding(pad, MobileUi.dp(context, 8), pad, 0)
            addView(edit)
        }
        return frame to edit
    }

    fun rename(context: Context, item: MediaEntry, onChanged: () -> Unit) {
        val (frame, edit) = field(context, ChannelCustomizations.displayName(context, item), false)
        val builder = AlertDialog.Builder(context)
            .setTitle("Rename channel")
            .setView(frame)
            .setPositiveButton("Save") { _, _ ->
                ChannelCustomizations.rename(context, item, edit.text.toString())
                Toast.makeText(context, "Channel renamed", Toast.LENGTH_SHORT).show()
                onChanged()
            }
            .setNegativeButton("Cancel", null)
        if (ChannelCustomizations.customName(context, item) != null) builder.setNeutralButton("Original name") { _, _ ->
            ChannelCustomizations.rename(context, item, "")
            onChanged()
        }
        builder.show()
    }

    fun number(context: Context, item: MediaEntry, onChanged: () -> Unit) {
        val current = ChannelCustomizations.number(context, item)
        val (frame, edit) = field(context, current?.toString().orEmpty(), true)
        val builder = AlertDialog.Builder(context)
            .setTitle("Channel number for ${item.name}")
            .setMessage("Numbered channels are listed first, in number order, in Live TV and the TV guide.")
            .setView(frame)
            .setPositiveButton("Save") { _, _ ->
                val n = edit.text.toString().trim().toIntOrNull()
                if (n == null || n <= 0 || n > 99_999) {
                    Toast.makeText(context, "Enter a number from 1 to 99999", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                ChannelCustomizations.setNumber(context, item, n)
                Toast.makeText(context, "${item.name} is now channel $n", Toast.LENGTH_SHORT).show()
                onChanged()
            }
            .setNegativeButton("Cancel", null)
        if (current != null) builder.setNeutralButton("Remove number") { _, _ ->
            ChannelCustomizations.setNumber(context, item, null)
            onChanged()
        }
        builder.show()
    }
}
