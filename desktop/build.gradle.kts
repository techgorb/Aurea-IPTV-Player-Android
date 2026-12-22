import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Aurea for Windows. Build with: gradlew -PaureaWindows :desktop:createDistributable
// The portable folder is written to desktop/build/compose/binaries/main/app/Aurea.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
}

// The Windows app has its own version number, separate from the Android apps.
val windowsVersion = "0.1.0"

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

// Kept apart from the UI because core's tests use it as well.
sourceSets { main { kotlin.srcDir("src/platform/kotlin") } }

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    // The JSON and XML readers that Android has built in.
    implementation("com.tdunning:json:1.8")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("net.sf.kxml:kxml2:2.3.0")
}

compose.desktop {
    application {
        mainClass = "com.techgorb.iptv.desktop.MainKt"
        nativeDistributions {
            packageName = "Aurea"
            packageVersion = windowsVersion
            description = "Aurea IPTV Player"
            vendor = "Aurea"
            windows { iconFile.set(file("packaging/aurea.ico")) }
        }
    }
}

tasks.register("printVersion") {
    val version = windowsVersion
    doLast { println(version) }
}
