package com.scantoar.fixtures

// loads the desktop opencv native library once per jvm for tests
object OpenCvTestSupport {
    private val loaded by lazy { nu.pattern.OpenCV.loadLocally(); true }

    // call before any test that uses opencv
    fun load() {
        check(loaded)
    }
}
