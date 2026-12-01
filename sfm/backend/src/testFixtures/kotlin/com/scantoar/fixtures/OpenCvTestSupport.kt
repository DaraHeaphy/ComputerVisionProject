package com.scantoar.fixtures

/** Loads the desktop OpenCV native library once per JVM. Call before any test that uses OpenCV. */
object OpenCvTestSupport {
    private val loaded by lazy { nu.pattern.OpenCV.loadLocally(); true }

    fun load() {
        check(loaded)
    }
}
