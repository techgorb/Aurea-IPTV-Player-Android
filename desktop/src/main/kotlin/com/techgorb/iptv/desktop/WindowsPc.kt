package com.techgorb.iptv.desktop

import com.techgorb.iptv.desktop.ui.PcServices
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File

/** Windows' own file windows, folders and clipboard. */
class WindowsPc(private val window: Frame) : PcServices {
    override fun pickPlaylist() = pick("Choose a playlist file", FileDialog.LOAD, "*.m3u;*.m3u8")
    override fun pickSaveFile(name: String) = pick("Save", FileDialog.SAVE, name)

    private fun pick(title: String, mode: Int, name: String): File? = FileDialog(window, title, mode).run {
        file = name
        isVisible = true
        files.firstOrNull().also { dispose() }
    }

    override fun openFolder(folder: File) { runCatching { folder.mkdirs(); Desktop.getDesktop().open(folder) } }
    override fun copy(text: String) { runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) } }
    override fun paste(): String =
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String }.getOrNull().orEmpty()
}
