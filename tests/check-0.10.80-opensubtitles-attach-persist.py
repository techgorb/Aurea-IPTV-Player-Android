#!/usr/bin/env python3
"""Regression guard for OpenSubtitles file persistence, menu discovery and activation."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
client = (SRC / "data/OpenSubtitlesClient.kt").read_text(encoding="utf-8")
importer = (SRC / "data/SubtitleFileImporter.kt").read_text(encoding="utf-8")
memory = (SRC / "data/SubtitleMemory.kt").read_text(encoding="utf-8")
vlc = (SRC / "ui/VlcFallbackActivity.kt").read_text(encoding="utf-8")
mobile = (SRC / "ui/MobilePlayerActivity.kt").read_text(encoding="utf-8")
overlay = (SRC / "ui/DownloadedSubtitleOverlay.kt").read_text(encoding="utf-8")
windows_gate = (ROOT / "scripts/check-opensubtitles-settings.ps1").read_text(encoding="ascii")

def block(text: str, start: str, end: str) -> str:
    a = text.find(start)
    assert a >= 0, f"Missing declaration: {start}"
    b = text.find(end, a + len(start))
    assert b > a, f"Missing block end: {end}"
    return text[a:b]

client_download = block(client, "fun download(context: Context", "private fun readBounded(")
assert client_download.count("SubtitleFileImporter.importBytes(") == 1
assert "return SubtitleFileImporter.importBytes(context, bytes, contentKey, \"OpenSubtitles\").file" in client_download
assert "val target = File(directory, \"$identity-$digest.$extension\")" in importer

# VLC is the primary route on supported streams. It must keep the already-imported
# app-private file. A second import can return the same deterministic target file,
# and deleting the first handle then erases the saved subtitle.
vlc_search = block(vlc, "private fun showSubtitleSearchPanel()", "private fun activateDownloadedSubtitle(")
assert len(__import__("re").findall(r"(?m)^\s*val file = OpenSubtitlesClient\.download\(", vlc_search)) == 1
assert "SubtitleFileImporter.importBytes(" not in vlc_search
assert ".delete()" not in vlc_search
assert "SubtitleMemory.save(" in vlc_search
assert "file, 0L, result.language" in vlc_search
assert "activateDownloadedSubtitle(downloadedFile)" in vlc_search
assert "require(file.isFile && file.length() > 0L)" in vlc_search

vlc_menu = block(vlc, "private fun showSubtitleTracks(", "private fun showPlaybackSpeeds(")
assert "SubtitleMemory.get(this, sourceId, itemUid)" in vlc_menu
assert '"Downloaded · ${saved.language.uppercase' in vlc_menu
assert "action = { activateDownloadedSubtitle(saved.file) }" in vlc_menu

vlc_activate = block(vlc, "private fun activateDownloadedSubtitle(", "private fun removeSavedSubtitle(")
assert "if (!file.isFile) return" in vlc_activate
assert "intent.putExtra(EXTRA_SUBTITLE_PATH, file.absolutePath)" in vlc_activate
assert "startPositionMs = position.coerceAtLeast(0L)" in vlc_activate
assert "active.setMedia(media)" in vlc_activate and "active.play()" in vlc_activate
vlc_media = block(vlc, "private fun createVlcMedia(", "/** A shorter but still conservative VOD cache")
assert "val file = File(subtitlePath)" in vlc_media
assert "if (file.isFile) media.addOption(\":sub-file=${file.absolutePath}\")" in vlc_media

# SubtitleMemory must keep a saved reference while its underlying file exists and
# expose it to the player menu on every reopen.
assert "require(file.isFile) { \"Subtitle file does not exist.\" }" in memory
assert "if (!file.isFile)" in memory
assert 'remove("${k}_file")' in memory

# Media3 path: persist then activate the separate cue overlay, without replacing
# the current MediaItem or preparing the player again.
mobile_download = block(mobile, "val savedFile = OpenSubtitlesClient.download(", "closeSubtitleSearchPanel()")
assert "DownloadedSubtitleParser.parse(savedFile, 0L)" in mobile_download
assert "SubtitleMemory.save(this@MobilePlayerActivity" in mobile_download
assert "savedFile to parsedCues" in mobile_download
assert "enableDownloadedSubtitle(downloaded.first)" in mobile
mobile_menu = block(mobile, "private fun showSubtitleMenu(", "private fun importPhoneSubtitle(")
assert 'title = "Downloaded · ${saved.language.uppercase' in mobile_menu
assert "action = { enableDownloadedSubtitle(saved.file) }" in mobile_menu
mobile_enable = block(mobile, "private fun enableDownloadedSubtitle(", "private fun searchOpenSubtitles(")
assert "DownloadedSubtitleParser.parse(file, saved?.offsetMs ?: 0L)" in mobile_enable
assert "DownloadedSubtitleOverlay(this@MobilePlayerActivity, videoHost)" in mobile_enable
assert "current MediaItem" in mobile_enable and "active.prepare()" not in mobile_enable
assert "parent.addView(label" in overlay and "fun show(parsedCues" in overlay

# The same contract must be enforced by Windows stage [9/12], not just CI.
assert "$vlcDownloadBlock" in windows_gate and r"activateDownloadedSubtitle\(downloadedFile\)" in windows_gate
assert "a second deterministic import followed by deletion" in windows_gate
assert "$vlcSubtitleMenu" in windows_gate and "$vlcActivateBlock" in windows_gate
assert "$vlcMediaBlock" in windows_gate and "$mobileDownloadBlock" in windows_gate
assert r"Downloaded.{0,4}\$\{saved\.language" in windows_gate
assert re.search(r"Downloaded.{0,4}\$\{saved\.language", "Downloaded · ${saved.language")

print("PASS: OpenSubtitles is imported once, retained in app storage, indexed in both subtitle menus and activated by VLC/Media3 without deleting the managed file or re-preparing Media3.")
