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

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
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
