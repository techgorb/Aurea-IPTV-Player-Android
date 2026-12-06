package android.content

import android.database.Cursor
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.InputStream

class ContentResolver(
    private var selectedBytes: ByteArray = byteArrayOf(),
    private var selectedName: String = "selected.srt"
) {
    fun setSelectedFile(bytes: ByteArray, name: String) {
        selectedBytes = bytes.copyOf()
        selectedName = name
    }

    fun query(
        uri: Uri,
        projection: Array<String>,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?
    ): Cursor? = object : Cursor {
        private var closed = false
        override fun moveToFirst(): Boolean = !closed
        override fun getString(index: Int): String = if (index == 0) selectedName else ""
        override fun close() { closed = true }
    }

    fun openInputStream(uri: Uri): InputStream? = ByteArrayInputStream(selectedBytes)
}
