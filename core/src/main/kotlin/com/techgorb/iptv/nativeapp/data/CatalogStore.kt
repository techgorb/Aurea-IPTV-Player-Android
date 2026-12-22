package com.techgorb.iptv.nativeapp.data

/** The parts of the catalogue database that the shared code uses. */
interface CatalogStore {
    fun mediaNames(sourceId: Long, kind: Kind, limit: Int): List<String>
    fun liveChannels(sourceId: Long, limit: Int, offset: Int): List<MediaEntry>
    /** Replaces the whole saved guide of one source. */
    fun replaceEpgFeed(sourceId: Long, entries: List<EpgProgram>)
}

/** What loading a source needs: new rows are set aside per session and replace the saved library in one go. */
interface CatalogImportStore : CatalogStore {
    fun count(sourceId: Long, kind: Kind): Int
    fun putLiveCategories(sourceId: Long, categories: List<Category>)
    fun putVodCategories(sourceId: Long, kind: Kind, categories: List<Category>)
    fun putVodPageProgress(sourceId: Long, kind: Kind, category: String, page: Int, finished: Boolean)
    fun putScanMedia(session: String, items: List<MediaEntry>)
    /** Replaces the saved [kinds] of the source with what the session loaded. */
    fun commitScan(session: String, sourceId: Long, kinds: Set<Kind>)
    fun abortScan(session: String)
}
