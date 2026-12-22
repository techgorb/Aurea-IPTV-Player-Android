import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.techgorb.iptv.nativeapp"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.techgorb.iptvplayer.native"
        minSdk = 29
        targetSdk = 34
        versionCode = 292
        versionName = "0.26.20"
        // Phones are ARM. Dropping the x86/x86_64 emulator copies of
        // LibVLC halves the APK; armeabi-v7a stays for older 32-bit phones.
        // -PaureaEmulatorTest adds x86 for the phone emulator test only (never released).
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") + (if (project.hasProperty("aureaEmulatorTest")) listOf("x86", "x86_64") else emptyList()) }
        // Emulator test builds only: StrictMode logs main-thread disk/database work.
        buildConfigField("boolean", "EMULATOR_TEST", if (project.hasProperty("aureaEmulatorTest")) "true" else "false")
        // The TV app (module :tv) compiles these same sources with IS_TV_APP = true.
        buildConfigField("boolean", "IS_TV_APP", "false")
    }
    // Store native libraries compressed inside the APK (they were stored raw,
    // which is what pushed the APK past 200 MB). Android unpacks them on install.
    // TV-only code (boot start, in-app installer) lives in src/tvOnly and is compiled by :tv only;
    // the phone APK gets the small stand-ins in src/phoneOnly.
    sourceSets { getByName("main") { java.srcDirs("src/main/java", "src/phoneOnly/java") } }
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += listOf("META-INF/*.kotlin_module", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "DebugProbesKt.bin") }
    }
    // A fixed signing key lets each new APK install over the previous one. CI points
    // AUREA_KEYSTORE at the saved key (alias androiddebugkey, passwords "android");
    // without it (local builds), Android's usual debug key is used.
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
    implementation(project(":core"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.google.zxing:core:3.5.3")
    // Phone only: camera QR scanner for "Send sources to TV" (Apache-2.0).
    implementation("com.journeyapps:zxing-android-embedded:4.3.0") { isTransitive = false }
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
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    // Google Cast sender; keep the stable Cast SDK / MediaRouter line (avoid the 23.0.0 beta MediaRouter dependency).
    implementation("androidx.mediarouter:mediarouter:1.8.0")
    implementation("com.google.android.gms:play-services-cast-framework:22.3.1")
    // Internal LibVLC first-choice player for broad stream/container support; Media3 remains the automatic fallback.
    implementation("org.videolan.android:libvlc-all:3.7.7")
    testImplementation("junit:junit:4.13.2")
    // Tests only: real Android code on a normal computer, and a made-up provider.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
