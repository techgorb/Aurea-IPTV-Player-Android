import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Shared logic for Android and Windows: plain Kotlin/JVM, no Android or desktop UI classes.
plugins { id("org.jetbrains.kotlin.jvm") }

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        // Whatever JDK runs the build, allow only what Java 17 has.
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

// The tests run the shared code with the Windows app's readers, storage and library, the same files it uses.
sourceSets { test { kotlin.srcDirs("../desktop/src/platform/kotlin", "../desktop/src/portal/kotlin") } }

dependencies {
    // Same versions as the Android apps.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    // Android has org.json built in, so it must not be packed into the APKs: compile only.
    // This one is Android's own code: same rules, and it keeps the provider's order.
    compileOnly("com.tdunning:json:1.8")
    // The XML reader's interface is part of Android too.
    compileOnly("xmlpull:xmlpull:1.1.3.1")
    testImplementation("com.google.code.gson:gson:2.11.0")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    testImplementation("com.tdunning:json:1.8")
    testImplementation("org.xerial:sqlite-jdbc:3.50.3.0")
    testImplementation("net.java.dev.jna:jna-platform:5.17.0")
    testImplementation("junit:junit:4.13.2")
}
