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

dependencies {
    // Same versions as the Android apps.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    // Android has org.json built in, so it must not be packed into the APKs: compile only.
    // This is Android's own version of the library, so Windows reads JSON the same way.
    compileOnly("com.vaadin.external.google:android-json:0.0.20131108.vaadin1")
    testImplementation("com.vaadin.external.google:android-json:0.0.20131108.vaadin1")
    testImplementation("junit:junit:4.13.2")
}
