package com.scantoar.session

import android.app.Activity
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session

/**
 * Owns the ARCore session: installs ARCore if needed, configures horizontal plane finding and raw depth
 * (when supported), and pauses, resumes and closes it with the activity.
 */
internal class ArSessionController(private val scanActivity: Activity) {
    private var ownedArCoreSession: Session? = null
    private var hasRequestedArCoreInstallation = false

    /** The session while resumed, or null while paused. Read from the GL thread. */
    @Volatile
    var runningSession: Session? = null
        private set

    /** True if the running session delivers ARCore raw depth. */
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

    /** Asks Play Services for AR to install ARCore once, or creates and configures a new session; null while the installer runs. */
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

    /** Pauses the running session, if any. */
    fun pause() {
        val arCoreSessionToPause = runningSession ?: return
        runningSession = null
        arCoreSessionToPause.pause()
    }

    /** Pauses and releases the session. */
    fun close() {
        pause()
        val arCoreSessionToClose = ownedArCoreSession ?: return
        ownedArCoreSession = null
        releaseSessionOnBackgroundThread(arCoreSessionToClose)
    }

    /** Closes the session on a background thread, because ARCore can take several seconds to release native session resources. */
    private fun releaseSessionOnBackgroundThread(arCoreSessionToClose: Session) {
        // ARCore can take several seconds to release native session resources.
        Thread({ arCoreSessionToClose.close() }, "arcore-session-close").start()
    }
}
