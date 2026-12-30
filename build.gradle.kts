buildscript {
    repositories { google() }
    // ReChord's D8/R8 override: the version bundled with AGP 8.10 cannot read Kotlin 2.3 metadata.
    dependencies { classpath("com.android.tools:r8:8.13.23") }
}

plugins {
    id("com.android.application") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.3.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.20" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.3.20" apply false
    id("com.google.devtools.ksp") version "2.3.7" apply false
}
