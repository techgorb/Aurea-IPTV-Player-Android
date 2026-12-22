package com.techgorb.iptv.nativeapp.data

/**
 * The catalogue's tables, for the Windows app. They are the ones Android's CatalogDatabase creates; a
 * test on the Android side compares the two, so a change there can't be forgotten here.
 */
object CatalogSchema {
    const val VERSION = 21

    val CREATE = listOf(
        "CREATE TABLE sources(id INTEGER PRIMARY KEY AUTOINCREMENT,name TEXT NOT NULL,type TEXT NOT NULL,server TEXT NOT NULL,username TEXT,password TEXT,mac TEXT,m3u_mode TEXT,follow_redirects INTEGER NOT NULL DEFAULT 1,allow_insecure_http INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE media(source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL,name TEXT NOT NULL,url TEXT,artwork TEXT,extension TEXT,parent_id TEXT,subtitle TEXT,stalker_meta TEXT DEFAULT '',epg_id TEXT DEFAULT '',uid TEXT NOT NULL,provider_added_at INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(source_id,uid,kind))",
        "CREATE INDEX idx_media_cat ON media(source_id,kind,category_id,name COLLATE NOCASE)",
        "CREATE INDEX idx_media_browse ON media(source_id,kind,name COLLATE NOCASE)",
        "CREATE INDEX idx_media_raw ON media(source_id,kind,id)",
        "CREATE INDEX idx_media_parent ON media(source_id,kind,parent_id,name COLLATE NOCASE)",
        "CREATE TABLE scan_media(session TEXT NOT NULL,source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL,name TEXT NOT NULL,url TEXT,artwork TEXT,extension TEXT,parent_id TEXT,subtitle TEXT,stalker_meta TEXT DEFAULT '',epg_id TEXT DEFAULT '',uid TEXT NOT NULL,provider_added_at INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(session,source_id,uid,kind))",
        "CREATE TABLE media_category_memberships(source_id INTEGER NOT NULL,kind TEXT NOT NULL,uid TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL DEFAULT '',PRIMARY KEY(source_id,kind,uid,category_id))",
        "CREATE INDEX idx_membership_browse ON media_category_memberships(source_id,kind,category_id,uid)",
        "CREATE TABLE scan_media_memberships(session TEXT NOT NULL,source_id INTEGER NOT NULL,kind TEXT NOT NULL,uid TEXT NOT NULL,category_id TEXT NOT NULL,category_name TEXT NOT NULL DEFAULT '',PRIMARY KEY(session,source_id,kind,uid,category_id))",
        "CREATE INDEX idx_scan_m3u_remap ON scan_media(session,source_id,kind,category_id,name COLLATE NOCASE)",
        "CREATE TABLE vod_raw_directory(source_id INTEGER NOT NULL,route_id TEXT NOT NULL,name TEXT NOT NULL,PRIMARY KEY(source_id,route_id))",
        "CREATE VIRTUAL TABLE media_search USING fts4(source_id,kind,uid,name,tokenize=unicode61)",
        "CREATE TABLE vod_categories(source_id INTEGER NOT NULL,kind TEXT NOT NULL,id TEXT NOT NULL,name TEXT NOT NULL,PRIMARY KEY(source_id,kind,id))",
        "CREATE TABLE vod_category_totals(source_id INTEGER NOT NULL,module TEXT NOT NULL,category_id TEXT NOT NULL,total INTEGER NOT NULL,kind_hint TEXT NOT NULL DEFAULT '',PRIMARY KEY(source_id,module,category_id))",
        "CREATE TABLE favorites(source_id INTEGER NOT NULL,id TEXT NOT NULL,kind TEXT NOT NULL,PRIMARY KEY(source_id,id,kind))",
        "CREATE TABLE vod_page_progress(source_id INTEGER NOT NULL,kind TEXT NOT NULL,category_id TEXT NOT NULL,last_page INTEGER NOT NULL,finished INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(source_id,kind,category_id))",
        "CREATE TABLE vod_category_checks(source_id INTEGER NOT NULL,route_id TEXT NOT NULL,PRIMARY KEY(source_id,route_id))",
        "CREATE TABLE stalker_index_progress(source_id INTEGER NOT NULL,route_id TEXT NOT NULL,last_page INTEGER NOT NULL DEFAULT 0,last_signature TEXT NOT NULL DEFAULT '',repeat_count INTEGER NOT NULL DEFAULT 0,finished INTEGER NOT NULL DEFAULT 0,page_size INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(source_id,route_id))",
        "CREATE TABLE epg_programs(source_id INTEGER NOT NULL,channel_id TEXT NOT NULL,start_ms INTEGER NOT NULL,end_ms INTEGER NOT NULL,title TEXT NOT NULL,description TEXT NOT NULL DEFAULT '',PRIMARY KEY(source_id,channel_id,start_ms))",
        "CREATE INDEX idx_epg_upcoming ON epg_programs(source_id,channel_id,end_ms)",
        "CREATE TABLE epg_checks(source_id INTEGER NOT NULL,channel_id TEXT NOT NULL,checked_ms INTEGER NOT NULL,PRIMARY KEY(source_id,channel_id))",
    )

    /** Every table except `sources` that holds rows of one source. */
    val SOURCE_TABLES = listOf("favorites", "media", "media_category_memberships", "vod_categories", "vod_raw_directory",
        "vod_category_totals", "vod_page_progress", "stalker_index_progress", "scan_media", "scan_media_memberships",
        "epg_programs", "epg_checks", "vod_category_checks")
}
