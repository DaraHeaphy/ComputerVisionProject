package com.scantoar.session

import android.app.Activity
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Session

internal class ArSessionController(private val activity: Activity) {
    private var session: Session? = null
    private var installationRequested = false

    @Volatile
    var runningSession: Session? = null
        private set

    fun resume(): Boolean {
        if (runningSession != null) return true

        val sessionToResume = session ?: createSession() ?: return false
        sessionToResume.resume()
        runningSession = sessionToResume
        return true
    }

    private fun createSession(): Session? {
        val installStatus = ArCoreApk.getInstance().requestInstall(activity, !installationRequested)
        if (installStatus == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
            installationRequested = true
            return null
        }

        return Session(activity).also { session = it }
    }

    fun pause() {
        val sessionToPause = runningSession ?: return
        runningSession = null
        sessionToPause.pause()
    }

    fun close() {
        pause()
        val sessionToClose = session ?: return
        session = null
        // ARCore can take several seconds to release native session resources.
        Thread({ sessionToClose.close() }, "arcore-session-close").start()
    }
}
