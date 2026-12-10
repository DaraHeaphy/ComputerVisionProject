package com.scantoar.session

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.scantoar.render.ScanVolumeWireframeRenderer
import com.scantoar.render.ScannedModelRenderer
import com.scantoar.shared.ScannedModel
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
    private var displayedModel: ScannedModel? = null
    private var showSurfaceMesh = true
    private var viewportWidthPixels = 0
    private var viewportHeightPixels = 0
    private var displayRotationAppliedToArCore: Int? = null
    private var arCoreSessionWithBoundCameraTexture: Session? = null
    private var hasLostCameraAccess = false

    fun showModelOnGlThread(model: ScannedModel?, showSurfaceMesh: Boolean) {
        displayedModel = model
        this.showSurfaceMesh = showSurfaceMesh
    }

    fun resetForResume() {
        arCoreSessionWithBoundCameraTexture = null
        displayRotationAppliedToArCore = null
        hasLostCameraAccess = false
    }

    override fun onSurfaceCreated(unusedGl: GL10?, unusedEglConfig: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        cameraBackgroundRenderer.initialize()
        scanVolumeWireframeRenderer.createGlResources()
        scannedModelRenderer.createGlResources()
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
        drawScanOverlayWhenTracked(arCoreFrame)
    }

    private fun drawScanOverlayWhenTracked(arCoreFrame: Frame) {
        val model = displayedModel
        scannedModelRenderer.uploadModelIfChanged(model, showSurfaceMesh)
        val arCoreCamera = arCoreFrame.camera
        if (arCoreCamera.trackingState != TrackingState.TRACKING) return
        arCoreCamera.getProjectionMatrix(projectionMatrix, 0, 0.02f, 20f)
        arCoreCamera.getViewMatrix(viewMatrix, 0)
        if (model == null) {
            val worldFromBox = scanVolumePlacement.trackedBoxPoseForRendering() ?: return
            scanVolumeWireframeRenderer.drawScanVolume(
                worldFromBox,
                scanVolumePlacement.scanVolumeSizeMetres,
                isLockedForScanning = isScanCapturing(),
                projectionMatrix = projectionMatrix,
                viewMatrix = viewMatrix,
            )
            return
        }
        val worldFromObjectPose = scanVolumePlacement.trackedWorldFromObjectPose() ?: return
        worldFromObjectPose.toMatrix(worldFromModelMatrix, 0)
        scannedModelRenderer.drawModel(projectionMatrix, viewMatrix, worldFromModelMatrix)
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
