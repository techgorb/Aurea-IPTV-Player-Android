import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Aurea for Windows. Build with: gradlew -PaureaWindows :desktop:createDistributable
// The portable folder is written to desktop/build/compose/binaries/main/app/Aurea.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
}

// The Windows app has its own version number, separate from the Android apps.
val windowsVersion = "0.2.0"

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
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    // The library file, and Windows' own encryption for logins.
    implementation("org.xerial:sqlite-jdbc:3.50.3.0")
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation(compose.desktop.uiTestJUnit4)
}

// Times and full error texts in the build log.
tasks.test { testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }

compose.desktop {
    application {
        mainClass = "com.techgorb.iptv.desktop.MainKt"
        nativeDistributions {
            packageName = "Aurea"
            packageVersion = windowsVersion
            description = "Aurea IPTV Player"
            vendor = "Aurea"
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
