package com.techgorb.iptv.nativeapp.ui

import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.imageLoader
import coil.request.ImageRequest

/**
 * Starts loading the pictures just past the edge of a list (the next row or two) while the
 * current ones are on screen, so they're ready when the remote gets there.
 */
object ImagePrefetch {
    /**
     * [urlAt] gives the picture for a position (null: none). [size] gives the size the list
     * shows it at (width, height in pixels), so the prefetched copy is the one that's used.
     */
    fun attach(list: RecyclerView, rowsAhead: Int = 2, size: () -> Pair<Int, Int>, urlAt: (Int) -> String?) {
        val requested = LinkedHashSet<String>()
        fun ahead() {
            val lm = list.layoutManager as? LinearLayoutManager ?: return
            val last = lm.findLastVisibleItemPosition()
            if (last == RecyclerView.NO_POSITION) return
            val span = (lm as? GridLayoutManager)?.spanCount ?: 1
            val count = list.adapter?.itemCount ?: return
            val end = minOf(count - 1, last + span * rowsAhead)
            if (end <= last) return
            val (w, h) = size()
            if (w <= 0 || h <= 0) return
            val loader = list.context.imageLoader
            for (p in last + 1..end) {
                val url = runCatching { urlAt(p) }.getOrNull()?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: continue
                if (!requested.add(url)) continue
                loader.enqueue(ImageRequest.Builder(list.context).data(url).size(w, h).build())
            }
            // Only remembers recent requests (the image cache keeps the pictures themselves).
            while (requested.size > 400) requested.remove(requested.first())
        }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) { ahead() }
        })
    }
}
