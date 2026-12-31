import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Aurea IPTV for Android TV / Google TV / Fire TV.
// A separate app (its own application ID, installs beside the phone app) built from the
// phone app's sources: same sources, guide, player and settings code. The TV behaviour
// (remote focus, side menu, sofa-sized layouts, start with the TV) is switched on by
// BuildConfig.IS_TV_APP. Only the manifest, banner and app ID are the TV module's own.
plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

// Same version as the phone app: one release carries both APKs.
val phoneGradle = rootProject.file("app/build.gradle.kts").readText()
val sharedVersionCode = Regex("""versionCode\s*=\s*(\d+)""").find(phoneGradle)!!.groupValues[1].toInt()
val sharedVersionName = Regex("""versionName\s*=\s*"([^"]+)"""").find(phoneGradle)!!.groupValues[1]

android {
    namespace = "com.techgorb.iptv.nativeapp"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.techgorb.iptvplayer.tv"
        minSdk = 29
        targetSdk = 34
        versionCode = sharedVersionCode
        versionName = sharedVersionName
        // TV boxes and sticks are ARM (armeabi-v7a for older 32-bit sticks).
        // -PaureaEmulatorTest adds x86 for the Android TV emulator test only (never released).
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") + (if (project.hasProperty("aureaEmulatorTest")) listOf("x86", "x86_64") else emptyList()) }
        buildConfigField("boolean", "EMULATOR_TEST", if (project.hasProperty("aureaEmulatorTest")) "true" else "false")
        buildConfigField("boolean", "IS_TV_APP", "true")
    }
    sourceSets {
        getByName("main") {
            manifest.srcFile("src/main/AndroidManifest.xml")
            java.srcDirs("../app/src/main/java", "../app/src/tvOnly/java")
            res.srcDirs("../app/src/main/res", "src/main/res")
            assets.srcDirs("../app/src/main/assets")
        }
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += listOf("META-INF/*.kotlin_module", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "DebugProbesKt.bin") }
    }
    // Same fixed signing key as the phone app (see app/build.gradle.kts).
    val aureaKeystore = System.getenv("AUREA_KEYSTORE")?.takeIf { it.isNotBlank() }?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (aureaKeystore != null) create("aurea") {
            storeFile = aureaKeystore
            storePassword = System.getenv("AUREA_KEYSTORE_PASSWORD") ?: "android"
            keyAlias = System.getenv("AUREA_KEY_ALIAS") ?: "androiddebugkey"
            keyPassword = System.getenv("AUREA_KEY_PASSWORD") ?: "android"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName(if (aureaKeystore != null) "aurea" else "debug") }
        // Published APKs are release builds: not debuggable, so Android runs them at full speed
        // (a debuggable app runs with optimisations off, which made weak TV boxes stutter).
        // Same signing key as before, so each one still installs over the previous version.
        release {
            isMinifyEnabled = false
            isDebuggable = false
            signingConfig = signingConfigs.getByName(if (aureaKeystore != null) "aurea" else "debug")
        }
    }
    buildFeatures { buildConfig = true }
    // The release build's lint pass is not a publishing gate here (CI time; checks run separately).
    lint { checkReleaseBuilds = false; abortOnError = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    // Installs the libraries' ready-made performance profiles on first launch (faster start and scrolling).
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil:2.7.0")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-datasource:1.5.1")
    implementation("androidx.media3:media3-extractor:1.5.1")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-exoplayer-smoothstreaming:1.5.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.media3:media3-database:1.5.1")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.mediarouter:mediarouter:1.8.0")
    implementation("com.google.android.gms:play-services-cast-framework:22.3.1")
    implementation("org.videolan.android:libvlc-all:3.7.7")
}
