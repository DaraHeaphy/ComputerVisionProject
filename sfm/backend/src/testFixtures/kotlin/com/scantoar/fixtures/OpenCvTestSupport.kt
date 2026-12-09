package com.scantoar.fixtures

// on android the app loads opencv; on the desktop jvm tests must load the native library themselves
object OpenCvTestSupport {
    private val loaded by lazy { nu.pattern.OpenCV.loadLocally(); true }

    fun load() {
        check(loaded)
    }
}
