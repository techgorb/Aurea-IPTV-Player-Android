# R4.8.1 audit summary

R4.8.1 is based on the exact complete R4.8 project ZIP and changes only the
stage-[7/12] Windows preflight reader/contract, its permanent Python regression,
and release documentation. The installed app identity and all Kotlin product
features are retained from R4.8.

The two failures in the supplied Windows output are accounted for: stale
`Picture size` assertion versus current `Aspect ratio` UI, and PowerShell 5.1
ANSI decoding of UTF-8 heart glyphs. All 113 Python regression scripts pass,
all 223 Kotlin files parse with Kotlin PSI, 33 XML files parse, and both release
audit scripts pass. The native Android Gradle build and direct Windows
PowerShell execution remain unverified in this environment.
