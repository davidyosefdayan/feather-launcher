import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The typing core: which letters are on which key, the word lists and predictions. Plain Kotlin
// with no Android in it, so it's shared by the keyboard and the launcher's search, and its tests
// run on the computer.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
