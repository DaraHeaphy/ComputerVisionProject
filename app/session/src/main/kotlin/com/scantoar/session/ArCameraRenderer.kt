package com.scantoar.session

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.scantoar.render.ScanVolumeWireframeRenderer
import com.scantoar.render.ScannedModelRenderer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** [onFrame] runs on the GL thread. The next ARCore update can invalidate the frame's data. */
internal class ArCameraRenderer(
    private val sessionController: ArSessionController,
    private val scanVolumePlacement: ScanVolumePlacement,
    private val isScanCapturing: () -> Boolean,
    private val displayRotation: () -> Int,
    private val onFrame: (Frame) -> Unit,
    private val onCameraUnavailable: (CameraNotAvailableException) -> Unit,
) : GLSurfaceView.Renderer {
    private val cameraBackgroundRenderer = CameraBackgroundRenderer()
    private val scanVolumeWireframeRenderer = ScanVolumeWireframeRenderer()
    private val scannedModelRenderer = ScannedModelRenderer()
    private val projectionMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val worldFromModelMatrix = FloatArray(16)
    private var reviewDisplay: ScanReviewDisplay? = null
    private val reviewPreview = ScanReviewPreview()
    private var viewportWidthPixels = 0
    private var viewportHeightPixels = 0
    private var displayRotationAppliedToArCore: Int? = null
    private var arCoreSessionWithBoundCameraTexture: Session? = null
    private var hasLostCameraAccess = false

    /** Sets the scan to review, or null to go back to placing the scan box. Takes effect on the next frame. */
    fun showModelOnGlThread(display: ScanReviewDisplay?) {
        reviewDisplay = display
    }

    /** Orbits the off-camera review preview by a finger drag, given in pixels. */
    fun orbitReview(offsetXPixels: Float, offsetYPixels: Float) {
        if (viewportWidthPixels > 0) {
            reviewPreview.orbit(offsetXPixels / viewportWidthPixels, offsetYPixels / viewportWidthPixels)
        }
    }

    /** Forgets per-session GL state so a resumed ARCore session gets the camera texture and display geometry again. */
    fun resetForResume() {
        arCoreSessionWithBoundCameraTexture = null
        displayRotationAppliedToArCore = null
        hasLostCameraAccess = false
    }

    /** Creates the GL resources of every renderer. A new surface loses all previous GPU objects. */
    override fun onSurfaceCreated(unusedGl: GL10?, unusedEglConfig: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        cameraBackgroundRenderer.initialize()
        scanVolumeWireframeRenderer.createGlResources()
        scannedModelRenderer.createGlResources()
        arCoreSessionWithBoundCameraTexture = null
    }

    /** Records the new viewport size; ARCore's display geometry is updated on the next frame. */
    override fun onSurfaceChanged(unusedGl: GL10?, widthPixels: Int, heightPixels: Int) {
        GLES20.glViewport(0, 0, widthPixels, heightPixels)
        viewportWidthPixels = widthPixels
        viewportHeightPixels = heightPixels
        displayRotationAppliedToArCore = null
    }

    /**
     * Draws one frame: either the off-camera review preview, or the camera image followed by
     * the scan box or the reconstructed model anchored in the AR scene.
     */
    override fun onDrawFrame(unusedGl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (viewportWidthPixels == 0 || viewportHeightPixels == 0) return
        val review = reviewDisplay
        if (review != null && !review.placeInCamera) {
            reviewPreview.draw(review, scannedModelRenderer, viewportWidthPixels, viewportHeightPixels)
            return
        }

        val runningArCoreSession = sessionController.runningSession ?: return
        if (hasLostCameraAccess) return

        bindCameraTextureToSessionIfNeeded(runningArCoreSession)
        updateArCoreDisplayGeometryIfNeeded(runningArCoreSession)

        val arCoreFrame = updateArCoreFrameOrReportCameraLoss(runningArCoreSession) ?: return
        if (arCoreFrame.timestamp == 0L) return
        cameraBackgroundRenderer.draw(arCoreFrame)
        onFrame(arCoreFrame)
        drawScanOverlayWhenTracked(arCoreFrame)
    }

    /** Draws the scan box wireframe, or the model placed at the box's pose, when ARCore is tracking. */
    private fun drawScanOverlayWhenTracked(arCoreFrame: Frame) {
        val review = reviewDisplay
        scannedModelRenderer.uploadModelIfChanged(review?.model, review?.drawSurface == true)
        val arCoreCamera = arCoreFrame.camera
        if (arCoreCamera.trackingState != TrackingState.TRACKING) return
        arCoreCamera.getProjectionMatrix(projectionMatrix, 0, 0.02f, 20f)
        arCoreCamera.getViewMatrix(viewMatrix, 0)
        if (review == null) {
            val worldFromBox = scanVolumePlacement.trackedScanBoxPose() ?: return
            scanVolumeWireframeRenderer.drawScanVolume(
                worldFromBox,
                scanVolumePlacement.scanVolumeSizeMetres,
                isLockedForScanning = isScanCapturing(),
                projectionMatrix = projectionMatrix,
                viewMatrix = viewMatrix,
            )
            return
        }
        val worldFromObjectPose = scanVolumePlacement.trackedScanBoxPose() ?: return
        worldFromObjectPose.toMatrix(worldFromModelMatrix, 0)
        scannedModelRenderer.drawModel(projectionMatrix, viewMatrix, worldFromModelMatrix, review.pointLimit)
    }

    /** Tells a new ARCore session which GL texture to stream the camera image into. */
    private fun bindCameraTextureToSessionIfNeeded(runningArCoreSession: Session) {
        if (arCoreSessionWithBoundCameraTexture === runningArCoreSession) return
        runningArCoreSession.setCameraTextureName(cameraBackgroundRenderer.cameraTextureId)
        arCoreSessionWithBoundCameraTexture = runningArCoreSession
    }

    /** Passes the display rotation and viewport size to ARCore when they change, so the camera image and projection fit the screen. */
    private fun updateArCoreDisplayGeometryIfNeeded(runningArCoreSession: Session) {
        val currentDisplayRotation = displayRotation()
        if (currentDisplayRotation == displayRotationAppliedToArCore) return
        runningArCoreSession.setDisplayGeometry(currentDisplayRotation, viewportWidthPixels, viewportHeightPixels)
        displayRotationAppliedToArCore = currentDisplayRotation
    }

    /** Advances ARCore to the latest frame, or reports once that another app took the camera. */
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
