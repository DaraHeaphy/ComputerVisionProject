package com.scantoar.session

import android.app.Activity
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session

internal class ArSessionController(private val scanActivity: Activity) {
    private var ownedArCoreSession: Session? = null
    private var hasRequestedArCoreInstallation = false

    @Volatile
    var runningSession: Session? = null
        private set

    val isRawDepthEnabled: Boolean
        get() = runningSession?.config?.depthMode == Config.DepthMode.RAW_DEPTH_ONLY

    /** Returns false when installation was requested and the activity must wait for the installer to return. */
    fun resume(): Boolean {
        if (runningSession != null) return true

        val arCoreSessionToResume = ownedArCoreSession
            ?: requestArCoreInstallationOrCreateSession()
            ?: return false
        arCoreSessionToResume.resume()
        runningSession = arCoreSessionToResume
        return true
    }

    private fun requestArCoreInstallationOrCreateSession(): Session? {
        val shouldPromptForArCoreInstallation = !hasRequestedArCoreInstallation
        val arCoreInstallStatus = ArCoreApk.getInstance()
            .requestInstall(scanActivity, shouldPromptForArCoreInstallation)
        if (arCoreInstallStatus == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
            hasRequestedArCoreInstallation = true
            return null
        }

        val newArCoreSession = Session(scanActivity)
        try {
            val scanSessionConfig = newArCoreSession.config
            scanSessionConfig.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
            if (newArCoreSession.isDepthModeSupported(Config.DepthMode.RAW_DEPTH_ONLY)) {
                scanSessionConfig.depthMode = Config.DepthMode.RAW_DEPTH_ONLY
            }
            newArCoreSession.configure(scanSessionConfig)
        } catch (configurationFailure: RuntimeException) {
            releaseSessionOnBackgroundThread(newArCoreSession)
            throw configurationFailure
        }
        ownedArCoreSession = newArCoreSession
        return newArCoreSession
    }

    fun pause() {
        val arCoreSessionToPause = runningSession ?: return
        runningSession = null
        arCoreSessionToPause.pause()
    }

    fun close() {
        pause()
        val arCoreSessionToClose = ownedArCoreSession ?: return
        ownedArCoreSession = null
        releaseSessionOnBackgroundThread(arCoreSessionToClose)
    }

    private fun releaseSessionOnBackgroundThread(arCoreSessionToClose: Session) {
        // ARCore can take several seconds to release native session resources.
        Thread({ arCoreSessionToClose.close() }, "arcore-session-close").start()
    }
}
