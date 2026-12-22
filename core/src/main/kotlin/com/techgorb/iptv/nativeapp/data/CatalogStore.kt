package com.techgorb.iptv.nativeapp.data

/** The parts of the catalogue database that the shared code uses. */
interface CatalogStore {
    fun mediaNames(sourceId: Long, kind: Kind, limit: Int): List<String>
    fun liveChannels(sourceId: Long, limit: Int, offset: Int): List<MediaEntry>
    /** Replaces the whole saved guide of one source. */
    fun replaceEpgFeed(sourceId: Long, entries: List<EpgProgram>)
}
