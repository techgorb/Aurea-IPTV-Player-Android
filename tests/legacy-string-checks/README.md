# Historical source-string checks (archived)

These 25 scripts were written for earlier Aurea TV releases and assert old
pre-native/v2-v3 file layouts, schema versions, or UI text. They are retained
for historical traceability only; **they are not release gates or trustworthy
current behavioral tests** for the native Kotlin application.

The active release suite is the 102 top-level Python regression scripts and
44 top-level Kotlin/JVM runners under `tests/`, plus the actual Android Gradle
compile, JUnit, lint and APK tasks in CI/Windows release scripts. Do not count
this archived directory as passed by the current suite: some historical
assertions still point to removed legacy files. Its wrappers are syntax-checked
but this archived group is excluded from active regression results.
