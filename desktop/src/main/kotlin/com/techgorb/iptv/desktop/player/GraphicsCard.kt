package com.techgorb.iptv.desktop.player

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.ptr.PointerByReference

/**
 * Whether this PC's graphics card can decode video. VLC has to be told: on a PC without a real card (a
 * virtual one, or one that lacks its driver) VLC 3 crashes while trying, and Aurea with it.
 */
internal class GraphicsCard private constructor(val name: String, val decodesVideo: Boolean) {
    companion object {
        /** Asked once; takes a moment, so not on the window's thread. */
        val here: GraphicsCard by lazy { runCatching(::ask).getOrElse { GraphicsCard("unknown (${it.javaClass.simpleName})", false) } }

        private fun ask(): GraphicsCard {
            // Where there is no Direct3D there is none of its trouble either.
            if (System.getProperty("aurea.forcecard") != null) return GraphicsCard("forced", true)
            if (!com.sun.jna.Platform.isWindows()) return GraphicsCard("not Windows", true)
            val used = mutableListOf<Pointer>()
            fun PointerByReference.keep(): Pointer? = value?.also { used += it }
            try {
                val device = PointerByReference()
                val context = PointerByReference()
                val made = Function.getFunction("d3d11", "D3D11CreateDevice")
                    .invokeInt(arrayOf(null, HARDWARE, null, VIDEO_SUPPORT, null, 0, SDK_VERSION, device, null, context))
                val d3d = device.keep()
                val immediate = context.keep()
                if (made < 0 || d3d == null || immediate == null) return GraphicsCard("no video support", false)

                val dxgi = d3d.ask("54ec77fa-1377-44e6-8c32-88fd5f44c84c")?.also { used += it } ?: return GraphicsCard("unknown", false)
                val adapter = PointerByReference().also { dxgi.call(GET_ADAPTER, it) }.keep() ?: return GraphicsCard("unknown", false)
                val about = Memory(512).apply { clear() }
                adapter.call(GET_DESCRIPTION, about)
                val name = about.getWideString(0)
                // Windows' own stand-in for a missing card: it draws with the processor.
                if (about.getInt(256) == MICROSOFT) return GraphicsCard(name, false)

                val video = d3d.ask("10ec4d5b-975a-4689-b9e4-d0aac30fe333")?.also { used += it }
                val decoder = immediate.ask("61f21c45-3c0e-4a74-9cea-67100d9ad5e4")?.also { used += it }
                return GraphicsCard(name, video != null && decoder != null && video.call(PROFILE_COUNT) > 0)
            } finally { used.asReversed().forEach { it.call(RELEASE) } }
        }

        /** Calls function number [index] of a Windows (COM) object. */
        private fun Pointer.call(index: Int, vararg values: Any?): Int =
            Function.getFunction(getPointer(0).getPointer(index * 8L)).invokeInt(arrayOf(this, *values))

        private fun Pointer.ask(id: String): Pointer? {
            val found = PointerByReference()
            return if (call(0, GUID("{$id}").apply { write() }.pointer, found) >= 0) found.value else null
        }

        private const val HARDWARE = 1
        private const val VIDEO_SUPPORT = 0x800
        private const val SDK_VERSION = 7
        private const val MICROSOFT = 0x1414
        private const val RELEASE = 2
        private const val GET_ADAPTER = 7
        private const val GET_DESCRIPTION = 8
        private const val PROFILE_COUNT = 11
    }
}
