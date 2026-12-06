#!/usr/bin/env python3
"""Guard the 0.10.80 SubtitleAppearance Media3 UnstableApi Lint correction."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
source_path = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/SubtitleAppearance.kt"
source = source_path.read_text(encoding="utf-8")
app_gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")

checks = {
    "SubtitleAppearance imports AndroidX OptIn explicitly":
        "import androidx.annotation.OptIn\n" in source,
    "SubtitleAppearance imports Media3 UnstableApi explicitly":
        "import androidx.media3.common.util.UnstableApi\n" in source,
    "applyTo is scoped with the AndroidX Media3 opt-in": bool(re.search(
        r"(?m)^\s*@OptIn\(UnstableApi::class\)\s*$\n\s*fun applyTo\(", source
    )),
    "the annotation is not shadowed by Kotlin OptIn":
        "import kotlin.OptIn" not in source,
    "all Media3 SubtitleView calls remain in the target file": all(
        token in source for token in (
            "subtitleView.setApplyEmbeddedStyles(false)",
            "subtitleView.setApplyEmbeddedFontSizes(false)",
            "subtitleView.setStyle(",
            "CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW",
            "subtitleView.setFixedTextSize(",
            "subtitleView.setBottomPaddingFraction(",
        )
    ),
    "the candidate release identity remains 0.10.86 / 181":
        'versionName = "0.10.86"' in app_gradle and "versionCode = 181" in app_gradle,
    "no Lint suppression or baseline workaround was introduced":
        '@Suppress("UnsafeOptInUsageError")' not in source
        and not (ROOT / "app/lint-baseline.xml").exists(),
}

for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + label)
failed = [label for label, passed in checks.items() if not passed]
if failed:
    raise SystemExit("SubtitleAppearance Media3 opt-in regression:\n- " + "\n- ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} subtitle Media3 opt-in checks")
