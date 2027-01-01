package dev.kpui.backend

// The JVM brings java.lang into every file; in the browser the package says where its Math is.
internal object Math {
    fun floor(value: Double): Double = kotlin.math.floor(value)
    fun abs(value: Double): Double = kotlin.math.abs(value)
}
