// Top-level build file

// R8 and D8 newer than the ones the Android plugin brings.
//
// litertlm-android has been compiled for Java 25 since 0.20.0 (class file
// version 69). The D8 inside AGP 8.7.3 (R8 8.7.18) stops at an older version:
// Kotlin compiles, and then mergeExtDexDebug dies with "Unsupported class file
// major version 69". Putting a newer R8 on the build classpath is the override
// Google documents; it changes how the APK is made, not what is in it.
//
// Remove this block when the Android plugin itself moves to 8.13 or later.
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("com.android.tools:r8:8.13.25")
    }
}

plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.3.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.3.0" apply false
}
