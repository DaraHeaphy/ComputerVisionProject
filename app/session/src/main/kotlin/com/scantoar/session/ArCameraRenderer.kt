package com.scantoar.session

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** [onFrame] runs on the GL thread. The next ARCore update can invalidate the frame's data. */
internal class ArCameraRenderer(
    private val sessionController: ArSessionController,
    private val scanVolumePlacement: ScanVolumePlacement,
    private val displayRotation: () -> Int,
    private val onFrame: (Frame) -> Unit,
    private val onCameraUnavailable: (CameraNotAvailableException) -> Unit,
) : GLSurfaceView.Renderer {
    private val cameraBackgroundRenderer = CameraBackgroundRenderer()
    private val scanVolumeWireframeRenderer = ScanVolumeWireframeRenderer()
    private var viewportWidthPixels = 0
    private var viewportHeightPixels = 0
    private var displayRotationAppliedToArCore: Int? = null
    private var arCoreSessionWithBoundCameraTexture: Session? = null
    private var hasLostCameraAccess = false

    fun resetForResume() {
        arCoreSessionWithBoundCameraTexture = null
        displayRotationAppliedToArCore = null
        hasLostCameraAccess = false
    }

    override fun onSurfaceCreated(unusedGl: GL10?, unusedEglConfig: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        cameraBackgroundRenderer.initialize()
        scanVolumeWireframeRenderer.initialize()
        arCoreSessionWithBoundCameraTexture = null
    }

    override fun onSurfaceChanged(unusedGl: GL10?, widthPixels: Int, heightPixels: Int) {
        GLES20.glViewport(0, 0, widthPixels, heightPixels)
        viewportWidthPixels = widthPixels
        viewportHeightPixels = heightPixels
        displayRotationAppliedToArCore = null
    }

    override fun onDrawFrame(unusedGl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        val runningArCoreSession = sessionController.runningSession ?: return
        if (hasLostCameraAccess || viewportWidthPixels == 0 || viewportHeightPixels == 0) return

        bindCameraTextureToSessionIfNeeded(runningArCoreSession)
        updateArCoreDisplayGeometryIfNeeded(runningArCoreSession)

        val arCoreFrame = updateArCoreFrameOrReportCameraLoss(runningArCoreSession) ?: return
        if (arCoreFrame.timestamp == 0L) return
        cameraBackgroundRenderer.draw(arCoreFrame)
        onFrame(arCoreFrame)
        drawScanVolumeWhenTracked(arCoreFrame)
    }

    private fun drawScanVolumeWhenTracked(arCoreFrame: Frame) {
        val arCoreCamera = arCoreFrame.camera
        if (arCoreCamera.trackingState != TrackingState.TRACKING) return
        val worldFromObjectPose = scanVolumePlacement.trackedWorldFromObjectPose() ?: return
        scanVolumeWireframeRenderer.draw(arCoreCamera, worldFromObjectPose)
    }

    private fun bindCameraTextureToSessionIfNeeded(runningArCoreSession: Session) {
        if (arCoreSessionWithBoundCameraTexture === runningArCoreSession) return
        runningArCoreSession.setCameraTextureName(cameraBackgroundRenderer.cameraTextureId)
        arCoreSessionWithBoundCameraTexture = runningArCoreSession
    }

    private fun updateArCoreDisplayGeometryIfNeeded(runningArCoreSession: Session) {
        val currentDisplayRotation = displayRotation()
        if (currentDisplayRotation == displayRotationAppliedToArCore) return
        runningArCoreSession.setDisplayGeometry(currentDisplayRotation, viewportWidthPixels, viewportHeightPixels)
        displayRotationAppliedToArCore = currentDisplayRotation
    }

    private fun updateArCoreFrameOrReportCameraLoss(runningArCoreSession: Session): Frame? {
        return try {
            runningArCoreSession.update()
        } catch (cameraUnavailableException: CameraNotAvailableException) {
            hasLostCameraAccess = true
            onCameraUnavailable(cameraUnavailableException)
            null
        }
    }
}
