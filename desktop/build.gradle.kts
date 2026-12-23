import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

// Aurea for Windows. Build with: gradlew -PaureaWindows :desktop:createDistributable
// The portable folder is written to desktop/build/compose/binaries/main/app/Aurea.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
}

// The Windows app has its own version number, separate from the Android apps.
val windowsVersion = "0.7.0"

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

// Kept apart from the UI because core's tests use it as well.
// src/portal is a pretend Stalker portal for the tests of both.
sourceSets { main { kotlin.srcDir("src/platform/kotlin") }; test { kotlin.srcDir("src/portal/kotlin") } }

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    // The JSON and XML readers that Android has built in.
    implementation("com.tdunning:json:1.8")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("net.sf.kxml:kxml2:2.3.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    // The library file, and Windows' own encryption for logins.
    implementation("org.xerial:sqlite-jdbc:3.50.3.0")
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation(compose.desktop.uiTestJUnit4)
}

// VLC's own files, unchanged, from VideoLAN's LGPL package. Left out: what a player inside Aurea never
// uses (VLC's own windows and scripts, streaming to others, recording, discs, visualisations, encoders).
val vlcPackage: Configuration by configurations.creating { isCanBeConsumed = false }
dependencies { vlcPackage("nuget:videolan.libvlc.windows:3.0.24@nupkg") }
val vlcChecksum = "3da3f37ee2b2b10e5c788d830a3b513658c36521ea1b0f966ed86eb69f41ef3c"
val vlcFolder = layout.buildDirectory.dir("vlc")
val vlcFiles by tasks.registering(Sync::class) {
    val nuget: FileCollection = vlcPackage
    val expected = vlcChecksum
    doFirst {
        val digest = MessageDigest.getInstance("SHA-256")
        nuget.singleFile.inputStream().use { input -> val b = ByteArray(1 shl 16); while (true) { val n = input.read(b); if (n < 0) break; digest.update(b, 0, n) } }
        check(digest.digest().joinToString("") { "%02x".format(it) } == expected) { "The VLC package is not the expected one" }
    }
    from({ zipTree(vlcPackage.singleFile) }) {
        include("build/x64/libvlc.dll", "build/x64/libvlccore.dll")
        fun plugins(folder: String, vararg names: String) = names.forEach { include("build/x64/plugins/$folder/${if (it == "*") it else "lib${it}_plugin.dll"}") }
        // "https" is VLC's main reader for http addresses too.
        plugins("access", "filesystem", "http", "https", "udp", "rtp", "live555", "access_mms", "idummy", "attachment")
        listOf("audio_filter", "audio_mixer", "audio_output", "codec", "d3d11", "d3d9", "demux", "packetizer", "stream_filter", "video_chroma").forEach { plugins(it, "*") }
        plugins("keystore", "memory_keystore")
        plugins("misc", "xml")
        plugins("text_renderer", "freetype")
        plugins("video_filter", "deinterlace", "blend", "scale", "fps", "transform", "adjust")
        plugins("video_output", "vmem", "vdummy")
        listOf("spatialaudio", "x26410b", "twolame", "qsv", "edummy", "crystalhd", "fluidsynth", "kate", "aom", "gme", "mod", "smf", "demux_chromecast")
            .forEach { exclude("**/lib${it}_plugin.dll") }
        eachFile { path = path.removePrefix("build/x64/") }
        includeEmptyDirs = false
    }
    into(vlcFolder.map { it.dir("windows/vlc") })
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(vlcFiles) }

// Times and full error texts in the build log.
tasks.test {
    if (org.gradle.internal.os.OperatingSystem.current().isWindows) {
        dependsOn(vlcFiles)
        systemProperty("aurea.vlc", vlcFolder.get().dir("windows").asFile.path)
    }
    testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

compose.desktop {
    application {
        mainClass = "com.techgorb.iptv.desktop.MainKt"
        nativeDistributions {
            packageName = "Aurea"
            packageVersion = windowsVersion
            description = "Aurea IPTV Player"
            vendor = "Aurea"
            appResourcesRootDir.set(vlcFolder)
            // What the libraries need from Java besides the basics: database access and secure connections.
            modules("java.sql", "jdk.crypto.ec", "jdk.unsupported")
            windows { iconFile.set(file("packaging/aurea.ico")) }
        }
    }
}

tasks.register("printVersion") {
    val version = windowsVersion
    doLast { println(version) }
}
