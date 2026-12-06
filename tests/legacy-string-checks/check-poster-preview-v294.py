#!/usr/bin/env python3
"""Source-level invariants only; actual ExoPlayer and image loading require device tests."""
from pathlib import Path
root=Path(__file__).resolve().parents[1]
ui=root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
b=(ui/'BrowserActivity.kt').read_text()
t=(ui/'TvUi.kt').read_text()
r=(ui/'VodRailsAdapter.kt').read_text()
p=(ui/'PosterSizing.kt').read_text()
checks={
 'Audible Live preview': 'created.volume=1f' in b and 'created.volume=0f' not in b,
 'Preview still cleaned on pause': 'override fun onPause()' in b and 'stopPreview()' in b,
 'Movie grid uses shared fixed portrait size': 'posterWidthDp=posterCardWidthDp' in b and 'if(poster) layoutParams=RecyclerView.LayoutParams(' in t,
 'Poster dimensions independent of side pane': 'PosterSizing.widthForScreen(screenDp,railWidthDp)' in b and 'syncFixedPosterGrid()' in b,
 'Span changes only after viewport layout': 'content.addOnLayoutChangeListener' in b,
 'Category rails use same portrait size': 'posterWidthDp=cardWidth' in r,
 'Portrait artwork ratio': '* 3) / 2' in p,
 'Rounded artwork clips properly': 'clipToOutline=true' in t,
 'Unloaded artwork uses a placeholder': 'holder.placeholder.visibility=View.VISIBLE' in t and 'listener(onSuccess=' in t,
 'Look-ahead artwork requests bounded': 'prefetchArtworkAhead(horizontal.context,index,6)' in r and 'coerceIn(1,7)' in t,
 'Horizontal ViewHolder cache bounded': 'setItemViewCacheSize(5)' in r,
 'All VOD paging remains active': 'loadMore(holder,false)' in r,
}
for label,condition in checks.items():
 if not condition: raise AssertionError(label)
print(f'PASS: {len(checks)} preview, portrait-poster, cache, and focus invariants')
