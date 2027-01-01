package dev.kpui.examples.apps.weather

// What the JVM brings into every file, for the weather's scene (see build.gradle.kts).

internal object Math {
    fun floorMod(value: Int, by: Int): Int = value.mod(by)
}
