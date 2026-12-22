import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Shared logic for Android and Windows: plain Kotlin/JVM, no Android or desktop UI classes.
plugins { id("org.jetbrains.kotlin.jvm") }

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    testImplementation("junit:junit:4.13.2")
}
