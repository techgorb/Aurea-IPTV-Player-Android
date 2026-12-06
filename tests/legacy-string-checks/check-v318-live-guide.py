from pathlib import Path
import re
root=Path(__file__).resolve().parent.parent
src=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlayerActivity.kt').read_text()
repo=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/EpgRepository.kt').read_text()
checks={
    'Current programme under channel name': 'programLabel.text=if(isLive)playingProgramme else ""' in src and 'playingProgramme=schedule.firstOrNull' in src,
    'Old movie/VOD compact bar height preserved': 'if(isLive)102 else 87' in src,
    'No synthetic schedule entries': 'EpgRepository(db)' in src and 'epgRepository.schedule(src,channel)' in src,
    'Full-screen retains one video player': src.count('ExoPlayer.Builder(this).build()')==1,
    'Channel picker & schedule dual-pane': 'channelBrowser.addView(channelColumn' in src and 'channelBrowser.addView(scheduleColumn' in src,
    'Dedicated control opens list': '"Channels and programme schedule",{openChannelBrowser()}' in src,
    'Remote left opens list': 'Kind.LIVE)openChannelBrowser()' in src,
    'Remote guide key opens list': 'KeyEvent.KEYCODE_GUIDE ->' in src and 'openChannelBrowser();return true' in src,
    'Guide focus follows channel': 'onFocusedPosition={index,_-> channels.getOrNull(index)?.let(::showScheduleFor)}' in src,
    'Guide identity considers source and uid': 'previous?.sourceId==channel.sourceId && previous.uid==channel.uid' in src,
    'Guide requests provider of highlighted channel': 'val src=db.source(channel.sourceId)' in src,
    'No network on main thread': 'withContext(Dispatchers.IO)' in repo,
    'Channel click does not hide panel': 'onClick={item ->\n                load(item)\n                // Keep the channel browser visible' in src,
    'Back dismisses browser': 'if(channelBrowser.visibility==View.VISIBLE) {closeChannelBrowser();return true}' in src,
    'One-minute live metadata refresh': 'handler.postDelayed(this,60_000L)' in src,
    'Jobs cancelled in lifecycle': src.count('guideJob?.cancel()')>=3 and 'handler.removeCallbacks(updateLiveProgramme)' in src,
}
for name,ok in checks.items():
    print(('PASS' if ok else 'FAIL'),name)
assert all(checks.values()),'v3.1.8 guide interaction contract failed'
