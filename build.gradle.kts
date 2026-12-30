// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.jetbrains.kotlin.jvm) apply false
    alias(libs.plugins.android.library) apply false
}

allprojects {
    group = "com.github.Edestuss0.MKC"
    version = System.getenv("VERSION") ?: "0.0.0-local"
}
