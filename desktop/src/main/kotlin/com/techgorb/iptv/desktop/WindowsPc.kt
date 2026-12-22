package com.techgorb.iptv.desktop

import com.sun.jna.Platform
import com.sun.jna.platform.win32.KnownFolders
import com.sun.jna.platform.win32.Shell32Util
import com.techgorb.iptv.desktop.ui.PcServices
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File

/** Windows' own file windows, folders and clipboard. */
class WindowsPc(private val window: Frame, private val close: () -> Unit) : PcServices {
    override fun quit() = close()
    override fun openPage(address: String) { runCatching { Desktop.getDesktop().browse(java.net.URI(address)) } }
    override fun pickPlaylist() = pick("Choose a playlist file", FileDialog.LOAD, "*.m3u;*.m3u8")
    override fun pickSaveFile(name: String) = pick("Save", FileDialog.SAVE, name)

    override fun pickSubtitle() = pick("Choose a subtitle file", FileDialog.LOAD, "*.srt;*.ass;*.ssa;*.vtt;*.sub")
    override val pictures: File by lazy {
        // Windows knows where Pictures really is: it can be in OneDrive or on another drive.
        val folder = if (Platform.isWindows()) runCatching { Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Pictures) }.getOrNull() else null
        File(folder ?: File(System.getProperty("user.home"), "Pictures").path, "Aurea")
    }

    private fun pick(title: String, mode: Int, name: String): File? = FileDialog(window, title, mode).run {
        file = name
        isVisible = true
        files.firstOrNull().also { dispose() }
    }

    override fun callAttention() { runCatching { java.awt.Taskbar.getTaskbar().requestWindowUserAttention(window) } }
    override fun openFolder(folder: File) { runCatching { folder.mkdirs(); Desktop.getDesktop().open(folder) } }
    override fun copy(text: String) { runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) } }
    override fun paste(): String =
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String }.getOrNull().orEmpty()
}
