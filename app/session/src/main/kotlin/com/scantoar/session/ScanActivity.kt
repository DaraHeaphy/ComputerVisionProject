package com.scantoar.session

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.ar.core.Frame
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.FatalException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableException
import com.scantoar.R
import com.scantoar.capture.CapturedScan
import com.scantoar.capture.KeyframeScanCapture
import com.scantoar.capture.KeyframeScanProgress
import org.opencv.android.OpenCVLoader

class ScanActivity : Activity() {
    private lateinit var arCoreSessionController: ArSessionController
    private lateinit var scanFixtureRecorder: ScanFixtureRecorder
    private lateinit var arCoreCameraRenderer: ArCameraRenderer
    private lateinit var scanModelControls: ScanModelControls
    private lateinit var scanVolumeSizeControls: ScanVolumeSizeControls
    private lateinit var scanVolumeTouchControls: ScanVolumeTouchControls
    private lateinit var cameraPreviewSurface: GLSurfaceView
    private lateinit var cameraStatusTextView: TextView
    private lateinit var cameraStatusActionButton: Button
    private lateinit var scanVolumeInstructionsTextView: TextView
    private lateinit var scanProgressTextView: TextView
    private lateinit var scanCaptureActionButton: Button
    private lateinit var retryFixtureSaveButton: Button
    private lateinit var adjustScanBoxButton: Button
    private lateinit var cameraStatusSection: LinearLayout

    private val keyframeScanCapture = KeyframeScanCapture()
    private val scanVolumePlacement = ScanVolumePlacement()
    private val horizontalSurfaceTracker = HorizontalSurfaceTracker()
    private val didOpenCvNativeLibraryLoad by lazy { OpenCVLoader.initLocal() }
    private var isScanActivityResumed = false
    private var isCameraPreviewResumed = false
    private var isCameraTrackingReady = false
    private var hasDetectedHorizontalSurface = false
    private var lastSurfaceAvailabilityReportedByGlThread: Boolean? = null
    private var hasRequestedCameraPermission = false
    private var lastCameraTrackingStateReportedByGlThread: TrackingState? = null
    private var lastAnchorTrackingStateReportedByGlThread: TrackingState? = null
    private var scanVolumeAnchorTrackingState: TrackingState? = null
    private var didLastScanVolumeTapMissSurface = false
    private var isAwaitingScanVolumePlacement = false
    private var isDraggingScanVolume = false
    private var latestScanProgressFromGlThread: KeyframeScanProgress? = null
    private var isAwaitingScanCommandResult = false
    private var scanFixtureSaveStatus: ScanFixtureSaveStatus? = null
    private var areScanBoxControlsOpen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasRequestedCameraPermission = savedInstanceState?.getBoolean(CAMERA_PERMISSION_REQUESTED_STATE_KEY) == true
        arCoreSessionController = ArSessionController(this)
        scanFixtureRecorder = ScanFixtureRecorder(applicationContext)
        cameraPreviewSurface = GLSurfaceView(this)
        arCoreCameraRenderer = ArCameraRenderer(
            sessionController = arCoreSessionController,
            scanVolumePlacement = scanVolumePlacement,
            isScanCapturing = { keyframeScanCapture.isCapturing },
            displayRotation = { cameraPreviewSurface.display?.rotation ?: Surface.ROTATION_0 },
            onFrame = ::reportTrackingAndCaptureKeyframeOnGlThread,
            onCameraUnavailable = ::pauseCameraPreviewAfterCameraLoss,
        )
        cameraPreviewSurface.setEGLContextClientVersion(2)
        cameraPreviewSurface.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        cameraPreviewSurface.setRenderer(arCoreCameraRenderer)
        cameraPreviewSurface.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        scanVolumeTouchControls = ScanVolumeTouchControls(
            cameraPreview = cameraPreviewSurface,
            onTap = ::queueScanVolumePlacementTap,
            onHold = ::queueScanVolumeDragStart,
            onDragMove = ::queueScanVolumeDragMove,
            onDragEnd = ::queueScanVolumeDragEnd,
            onTwist = ::queueScanVolumeTwist,
            onScroll = { offsetX, offsetY ->
                if (scanModelControls.isShowingModel && !scanModelControls.isPlacingModel) {
                    cameraPreviewSurface.queueEvent { arCoreCameraRenderer.orbitReview(offsetX, offsetY) }
                    cameraPreviewSurface.requestRender()
                }
            },
        )
        scanVolumeSizeControls = ScanVolumeSizeControls(
            context = this,
            restoredSizeCentimetres = savedInstanceState?.getIntArray(SCAN_VOLUME_SIZE_STATE_KEY),
            onSizeChanged = ::queueScanVolumeResize,
        )
        scanVolumeSizeControls.reportCurrentSize()
        scanModelControls = ScanModelControls(
            activity = this,
            showReview = { display ->
                cameraPreviewSurface.queueEvent { arCoreCameraRenderer.showModelOnGlThread(display) }
                cameraPreviewSurface.requestRender()
            },
            onControlsChanged = ::updateScanCaptureControls,
        )
        setContentView(createCameraPreviewWithStatusOverlay())
        updateScanCaptureControls()
        intent.getStringExtra(EXTRA_SAVED_SCAN_NAME)?.let(scanModelControls::loadSavedModel)
    }

    @Deprecated("Kept for Android versions below the predictive back API")
    override fun onBackPressed() {
        requestReturnHome()
    }

    private fun requestReturnHome() {
        val hasUnsavedWork = latestScanProgressFromGlThread?.isCapturing == true ||
            scanModelControls.isBusy || scanModelControls.hasUnsavedModel
        if (!hasUnsavedWork) {
            finish()
            return
        }
        AlertDialog.Builder(this).setTitle(R.string.discard_scan_title)
            .setMessage(R.string.discard_scan_message)
            .setPositiveButton(R.string.leave_scan) { _, _ -> finish() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        isScanActivityResumed = true
        resumeArCameraPreviewIfPermissionGranted()
    }

    override fun onPause() {
        isScanActivityResumed = false
        pauseCameraPreviewAndArCoreSession()
        super.onPause()
    }

    override fun onDestroy() {
        scanModelControls.close()
        arCoreSessionController.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(CAMERA_PERMISSION_REQUESTED_STATE_KEY, hasRequestedCameraPermission)
        outState.putIntArray(SCAN_VOLUME_SIZE_STATE_KEY, scanVolumeSizeControls.selectedSizeCentimetres())
        super.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_REQUEST_CODE) {
            resumeArCameraPreviewIfPermissionGranted()
        }
    }

    private fun resumeArCameraPreviewIfPermissionGranted() {
        if (!isScanActivityResumed || isCameraPreviewResumed) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            showCameraPermissionRequestOrSettings()
            return
        }

        if (resumeArCoreSessionOrShowStartupStatus()) resumeCameraPreviewRendering()
    }

    private fun resumeArCoreSessionOrShowStartupStatus(): Boolean {
        val isArCoreSessionRunning = try {
            arCoreSessionController.resume()
        } catch (exception: UnavailableDeviceNotCompatibleException) {
            Log.w(TAG, "ARCore device unsupported", exception)
            showCameraStatus(R.string.arcore_device_unsupported)
            return false
        } catch (exception: UnavailableException) {
            showArCoreStartupFailure(exception)
            return false
        } catch (exception: FatalException) {
            showArCoreStartupFailure(exception)
            return false
        } catch (exception: CameraNotAvailableException) {
            showCameraUnavailableWithRetry(exception)
            return false
        } catch (_: SecurityException) {
            showCameraPermissionRequestOrSettings()
            return false
        }
        if (!isArCoreSessionRunning) showCameraStatus(R.string.waiting_for_arcore)
        return isArCoreSessionRunning
    }

    private fun resumeCameraPreviewRendering() {
        showCameraStatusWithOpenCvWarningIfNeeded(R.string.starting_camera)
        cameraPreviewSurface.queueEvent {
            lastCameraTrackingStateReportedByGlThread = null
            lastSurfaceAvailabilityReportedByGlThread = null
            lastAnchorTrackingStateReportedByGlThread = null
            scanVolumePlacement.clearPendingInteractions()
            arCoreCameraRenderer.resetForResume()
        }
        isCameraPreviewResumed = true
        cameraPreviewSurface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        cameraPreviewSurface.onResume()
    }

    private fun pauseCameraPreviewAndArCoreSession() {
        isCameraPreviewResumed = false
        isCameraTrackingReady = false
        hasDetectedHorizontalSurface = false
        scanVolumeAnchorTrackingState = null
        isAwaitingScanVolumePlacement = false
        isDraggingScanVolume = false
        scanVolumeTouchControls.cancelActiveDrag()
        updateScanCaptureControls()
        // The GL thread can still be inside Session.update() until the surface pauses.
        cameraPreviewSurface.onPause()
        arCoreSessionController.pause()
    }

    private fun showCameraPermissionRequestOrSettings() {
        val mustOpenSettingsToGrantCameraPermission = hasRequestedCameraPermission &&
            !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        if (mustOpenSettingsToGrantCameraPermission) {
            showCameraStatus(R.string.camera_permission_required, R.string.open_settings) {
                val appDetailsSettingsUri = Uri.fromParts("package", packageName, null)
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appDetailsSettingsUri))
            }
            return
        }

        showCameraStatus(R.string.camera_permission_required, R.string.allow_camera) {
            hasRequestedCameraPermission = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_PERMISSION_REQUEST_CODE)
        }
    }

    private fun queueScanVolumePlacementTap(tap: ScanVolumeScreenPoint) {
        if (!isCameraPreviewResumed || !isCameraTrackingReady || isAwaitingScanCommandResult || isDraggingScanVolume) return
        if (latestScanProgressFromGlThread?.isCapturing == true || scanModelControls.isBusy) return
        if (scanModelControls.isShowingModel && !scanModelControls.isPlacingModel) return
        isAwaitingScanVolumePlacement = true
        updateScanCaptureControls()
        cameraPreviewSurface.queueEvent { scanVolumePlacement.queuePlacementTap(tap) }
    }

    private fun queueScanVolumeDragStart(holdPoint: ScanVolumeScreenPoint): Boolean {
        if (!canMoveOrRotatePlacement()) return false
        isDraggingScanVolume = true
        didLastScanVolumeTapMissSurface = false
        cameraPreviewSurface.queueEvent { scanVolumePlacement.queueDragStart(holdPoint) }
        updateScanCaptureControls()
        return true
    }

    private fun queueScanVolumeDragMove(pointer: ScanVolumeScreenPoint) {
        cameraPreviewSurface.queueEvent { scanVolumePlacement.queueDragMove(pointer) }
    }

    private fun queueScanVolumeDragEnd(releasePoint: ScanVolumeScreenPoint?) {
        if (releasePoint == null) {
            cameraPreviewSurface.queueEvent { scanVolumePlacement.cancelDrag() }
            endScanVolumeDragOnUiThread()
        } else {
            cameraPreviewSurface.queueEvent { scanVolumePlacement.queueDragRelease(releasePoint) }
        }
    }

    private fun endScanVolumeDragOnUiThread() {
        if (!isDraggingScanVolume) return
        isDraggingScanVolume = false
        updateScanCaptureControls()
    }

    private fun queueScanVolumeResize(widthMetres: Float, heightMetres: Float, depthMetres: Float) {
        cameraPreviewSurface.queueEvent {
            if (!keyframeScanCapture.isCapturing) {
                scanVolumePlacement.resizeScanVolume(widthMetres, heightMetres, depthMetres)
            }
        }
        cameraPreviewSurface.requestRender()
    }

    private fun queueScanVolumeTwist(deltaYawRadians: Float) {
        if (!canMoveOrRotatePlacement()) return
        cameraPreviewSurface.queueEvent {
            if (!keyframeScanCapture.isCapturing) scanVolumePlacement.rotateScanVolume(deltaYawRadians)
        }
    }

    private fun reportTrackingAndCaptureKeyframeOnGlThread(arCoreFrame: Frame) {
        val cameraTrackingState = arCoreFrame.camera.trackingState
        postCameraTrackingStatusIfChanged(cameraTrackingState)
        postSurfaceAvailabilityIfChanged(arCoreFrame, cameraTrackingState)
        placeScanVolumeAtPendingTap(arCoreFrame, cameraTrackingState)
        val canMoveScanVolume = cameraTrackingState == TrackingState.TRACKING && !keyframeScanCapture.isCapturing
        if (scanVolumePlacement.updateDragOnTrackedPlane(arCoreFrame, canMoveScanVolume)) {
            runOnUiThread(::endScanVolumeDragOnUiThread)
        }

        val anchorTrackingState = scanVolumePlacement.anchorTrackingState
        postScanVolumeTrackingStatusIfChanged(anchorTrackingState)

        val updatedScanCaptureProgress = updateCaptureForPlacedScanVolume(arCoreFrame, anchorTrackingState) ?: return
        dispatchScanCaptureProgressFromGlThread(updatedScanCaptureProgress)
    }

    private fun updateCaptureForPlacedScanVolume(
        arCoreFrame: Frame,
        anchorTrackingState: TrackingState?,
    ): KeyframeScanProgress? {
        if (!keyframeScanCapture.isCapturing) return null
        if (anchorTrackingState == TrackingState.STOPPED) return keyframeScanCapture.finishScan()
        val worldFromObjectPose = scanVolumePlacement.trackedScanBoxPose() ?: return null
        return keyframeScanCapture.captureKeyframeIfCameraMoved(arCoreFrame, worldFromObjectPose)
    }

    private fun placeScanVolumeAtPendingTap(arCoreFrame: Frame, cameraTrackingState: TrackingState) {
        val canPlaceScanVolume = cameraTrackingState == TrackingState.TRACKING && !keyframeScanCapture.isCapturing
        val didPlaceScanVolume = scanVolumePlacement.placePendingTapOnHorizontalSurface(arCoreFrame, canPlaceScanVolume)
            ?: return
        runOnUiThread {
            isAwaitingScanVolumePlacement = false
            didLastScanVolumeTapMissSurface = !didPlaceScanVolume
            updateScanCaptureControls()
        }
    }

    private fun postScanVolumeTrackingStatusIfChanged(anchorTrackingState: TrackingState?) {
        if (anchorTrackingState == lastAnchorTrackingStateReportedByGlThread) return
        lastAnchorTrackingStateReportedByGlThread = anchorTrackingState
        runOnUiThread {
            if (!isCameraPreviewResumed) return@runOnUiThread
            scanVolumeAnchorTrackingState = anchorTrackingState
            updateScanCaptureControls()
        }
    }

    private fun postCameraTrackingStatusIfChanged(cameraTrackingState: TrackingState) {
        if (cameraTrackingState == lastCameraTrackingStateReportedByGlThread) return
        lastCameraTrackingStateReportedByGlThread = cameraTrackingState

        val statusMessageResourceId = when (cameraTrackingState) {
            TrackingState.TRACKING -> R.string.tracking_ready
            TrackingState.PAUSED -> R.string.tracking_paused
            TrackingState.STOPPED -> R.string.tracking_stopped
        }
        runOnUiThread {
            if (!isCameraPreviewResumed) return@runOnUiThread
            isCameraTrackingReady = cameraTrackingState == TrackingState.TRACKING
            showCameraStatusWithOpenCvWarningIfNeeded(statusMessageResourceId)
            updateScanCaptureControls()
        }
    }

    private fun postSurfaceAvailabilityIfChanged(frame: Frame, cameraTrackingState: TrackingState) {
        val hasTrackedSurface = horizontalSurfaceTracker.hasTrackedSurface(frame, cameraTrackingState)
        if (hasTrackedSurface == lastSurfaceAvailabilityReportedByGlThread) return
        lastSurfaceAvailabilityReportedByGlThread = hasTrackedSurface
        runOnUiThread {
            if (!isCameraPreviewResumed) return@runOnUiThread
            hasDetectedHorizontalSurface = hasTrackedSurface
            updateScanCaptureControls()
        }
    }

    private fun queueStartOrFinishScan() {
        if (!isCameraPreviewResumed || isAwaitingScanCommandResult || isDraggingScanVolume) return
        if (scanFixtureSaveStatus == ScanFixtureSaveStatus.Saving || scanModelControls.isBusy ||
            scanModelControls.isShowingModel
        ) return
        val shouldFinishCurrentScan = latestScanProgressFromGlThread?.isCapturing == true
        if (!shouldFinishCurrentScan && (!canStartScan() || isAwaitingScanVolumePlacement)) return

        isAwaitingScanCommandResult = true
        updateScanCaptureControls()
        cameraPreviewSurface.queueEvent {
            val updatedScanCaptureProgress = if (shouldFinishCurrentScan) {
                if (keyframeScanCapture.isCapturing) keyframeScanCapture.finishScan() else null
            } else {
                scanVolumePlacement.snapshotTrackedScanVolume()?.let { trackedScanVolume ->
                    keyframeScanCapture.startNewScan(trackedScanVolume, arCoreSessionController.isRawDepthEnabled)
                }
            }
            dispatchScanCaptureProgressFromGlThread(updatedScanCaptureProgress, isScanCommandResult = true)
        }
    }

    private fun dispatchScanCaptureProgressFromGlThread(
        scanCaptureProgress: KeyframeScanProgress?,
        isScanCommandResult: Boolean = false,
    ) {
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (isScanCommandResult) isAwaitingScanCommandResult = false
            if (scanCaptureProgress == null) {
                updateScanCaptureControls()
            } else {
                applyScanCaptureProgressToControls(scanCaptureProgress)
            }
        }

        // A completed scan can be saved even if the activity disappears before its UI callback runs.
        scanCaptureProgress?.newlyCompletedScan?.let(::writeScanFixtureAndReportResult)
    }

    private fun applyScanCaptureProgressToControls(scanCaptureProgress: KeyframeScanProgress) {
        if (scanCaptureProgress.isCapturing && latestScanProgressFromGlThread?.isCapturing != true) {
            scanFixtureSaveStatus = null
            didLastScanVolumeTapMissSurface = false
            scanModelControls.clearStatusForNewScan()
        }

        val completedScan = scanCaptureProgress.newlyCompletedScan
        if (completedScan == null) {
            latestScanProgressFromGlThread = scanCaptureProgress
        } else {
            latestScanProgressFromGlThread = scanCaptureProgress.copy(newlyCompletedScan = null)
            scanFixtureSaveStatus = ScanFixtureSaveStatus.Saving
            scanModelControls.reconstruct(completedScan, didOpenCvNativeLibraryLoad)
        }
        updateScanCaptureControls()
    }

    private fun writeScanFixtureAndReportResult(completedScan: CapturedScan) {
        scanFixtureRecorder.saveFixture(completedScan) { savedFixtureResult ->
            if (isDestroyed) return@saveFixture
            scanFixtureSaveStatus = savedFixtureResult.fold(
                onSuccess = { fixtureDirectory -> ScanFixtureSaveStatus.Saved(fixtureDirectory.name) },
                onFailure = { writeFailure ->
                    Log.w(TAG, "Could not save scan fixture", writeFailure)
                    ScanFixtureSaveStatus.Failed(completedScan)
                },
            )
            updateScanCaptureControls()
        }
    }

    private fun retrySavingCompletedScanFixture() {
        if (isAwaitingScanCommandResult) return
        val failedSave = scanFixtureSaveStatus as? ScanFixtureSaveStatus.Failed ?: return
        scanFixtureSaveStatus = ScanFixtureSaveStatus.Saving
        updateScanCaptureControls()
        writeScanFixtureAndReportResult(failedSave.completedScan)
    }

    private fun updateScanCaptureControls() {
        val scanCaptureProgress = latestScanProgressFromGlThread
        val showBoxControls = canAdjustPlacedScanVolume()
        scanVolumeSizeControls.showWhileBoxCanBeResized(showBoxControls && areScanBoxControlsOpen)
        adjustScanBoxButton.visibility = if (showBoxControls) View.VISIBLE else View.GONE
        adjustScanBoxButton.setText(if (areScanBoxControlsOpen) R.string.hide_scan_box_controls else R.string.adjust_scan_box)
        cameraStatusSection.visibility = if (scanModelControls.isBusy ||
            scanModelControls.isShowingModel && !scanModelControls.isPlacingModel
        ) View.GONE else View.VISIBLE
        cameraStatusTextView.visibility = if (isCameraTrackingReady && didOpenCvNativeLibraryLoad) {
            View.GONE
        } else {
            View.VISIBLE
        }
        updateScanVolumeInstructions(isScanCapturing = scanCaptureProgress?.isCapturing == true)
        updateScanCaptureActionButton(scanCaptureProgress)
        updateScanProgressText(scanCaptureProgress)
        retryFixtureSaveButton.visibility =
            if (scanFixtureSaveStatus is ScanFixtureSaveStatus.Failed) View.VISIBLE else View.GONE
        retryFixtureSaveButton.isEnabled = !isAwaitingScanCommandResult
        scanModelControls.updateButtons()
    }

    private fun updateScanCaptureActionButton(scanCaptureProgress: KeyframeScanProgress?) {
        val isScanCapturing = scanCaptureProgress?.isCapturing == true
        val shouldShowScanCaptureAction = isCameraPreviewResumed && (canStartScan() || isScanCapturing) &&
            !scanModelControls.isShowingModel
        scanCaptureActionButton.visibility = if (shouldShowScanCaptureAction) View.VISIBLE else View.GONE
        scanCaptureActionButton.isEnabled = !isAwaitingScanCommandResult && !isAwaitingScanVolumePlacement &&
            !isDraggingScanVolume && scanFixtureSaveStatus != ScanFixtureSaveStatus.Saving && !scanModelControls.isBusy
        scanCaptureActionButton.setText(
            when {
                isScanCapturing -> R.string.finish_scan
                scanCaptureProgress == null -> R.string.start_scan
                else -> R.string.start_new_scan
            },
        )
    }

    private fun canStartScan(): Boolean =
        isCameraTrackingReady && scanVolumeAnchorTrackingState == TrackingState.TRACKING

    private fun canAdjustPlacedScanVolume(): Boolean =
        canMoveOrRotatePlacement() && !scanModelControls.isShowingModel

    private fun canMoveOrRotatePlacement(): Boolean =
        isCameraPreviewResumed && canStartScan() && latestScanProgressFromGlThread?.isCapturing != true &&
            !isAwaitingScanCommandResult && !isAwaitingScanVolumePlacement && !isDraggingScanVolume &&
            !scanModelControls.isBusy && (!scanModelControls.isShowingModel || scanModelControls.isPlacingModel)

    private fun updateScanVolumeInstructions(isScanCapturing: Boolean) {
        val scanVolumeInstructionsResourceId = when {
            !isCameraPreviewResumed || !isCameraTrackingReady -> null
            scanVolumeAnchorTrackingState == TrackingState.PAUSED -> R.string.scan_volume_tracking_paused
            scanModelControls.isBusy -> null
            isScanCapturing -> null
            scanModelControls.isShowingModel && !scanModelControls.isPlacingModel -> null
            !hasDetectedHorizontalSurface -> R.string.scanning_for_surface
            didLastScanVolumeTapMissSurface -> R.string.scan_volume_surface_not_found
            isDraggingScanVolume && scanModelControls.isPlacingModel -> R.string.drag_reconstructed_model
            isDraggingScanVolume -> R.string.scan_volume_dragging
            scanModelControls.isPlacingModel && scanVolumeAnchorTrackingState == TrackingState.TRACKING ->
                R.string.adjust_reconstructed_model
            scanModelControls.isPlacingModel -> R.string.place_reconstructed_model
            scanVolumeAnchorTrackingState == TrackingState.TRACKING -> R.string.scan_volume_placed
            else -> R.string.place_scan_volume
        }
        if (scanVolumeInstructionsResourceId == null) {
            scanVolumeInstructionsTextView.visibility = View.GONE
            return
        }

        scanVolumeInstructionsTextView.setText(scanVolumeInstructionsResourceId)
        scanVolumeInstructionsTextView.visibility = View.VISIBLE
    }

    private fun updateScanProgressText(scanCaptureProgress: KeyframeScanProgress?) {
        if (scanCaptureProgress == null || scanModelControls.isBusy || scanModelControls.isShowingModel ||
            (!isCameraPreviewResumed && scanCaptureProgress.isCapturing)
        ) {
            scanProgressTextView.visibility = View.GONE
            return
        }

        scanProgressTextView.text = if (scanCaptureProgress.isCapturing) {
            getString(R.string.scan_capture_progress, scanCaptureProgress.capturedKeyframeCount)
        } else {
            completedScanStatusText(scanCaptureProgress.capturedKeyframeCount)
        }
        scanProgressTextView.visibility = View.VISIBLE
    }

    private fun completedScanStatusText(capturedKeyframeCount: Int): String {
        val captureSummary = getString(R.string.scan_capture_finished, capturedKeyframeCount)
        val fixtureSummary = when (val fixtureSaveStatus = scanFixtureSaveStatus) {
            ScanFixtureSaveStatus.Saving -> getString(R.string.saving_scan_fixture)
            is ScanFixtureSaveStatus.Saved -> getString(R.string.scan_fixture_saved, fixtureSaveStatus.directoryName)
            is ScanFixtureSaveStatus.Failed -> getString(R.string.scan_fixture_save_failed)
            null -> getString(R.string.scan_fixture_no_keyframes)
        }
        return "$captureSummary\n$fixtureSummary"
    }

    private fun pauseCameraPreviewAfterCameraLoss(cameraUnavailableException: CameraNotAvailableException) {
        runOnUiThread {
            if (!isCameraPreviewResumed) return@runOnUiThread
            pauseCameraPreviewAndArCoreSession()
            showCameraUnavailableWithRetry(cameraUnavailableException)
        }
    }

    private fun showCameraUnavailableWithRetry(cameraUnavailableException: CameraNotAvailableException) {
        Log.w(TAG, "ARCore camera unavailable", cameraUnavailableException)
        showCameraStatus(
            messageResourceId = R.string.camera_unavailable,
            actionLabelResourceId = R.string.retry_camera,
            onActionButtonClick = ::resumeArCameraPreviewIfPermissionGranted,
        )
    }

    private fun showArCoreStartupFailure(arCoreStartupException: Exception) {
        Log.w(TAG, "ARCore unavailable", arCoreStartupException)
        showCameraStatus(R.string.arcore_unavailable)
    }

    private fun showCameraStatusWithOpenCvWarningIfNeeded(statusMessageResourceId: Int) {
        showCameraStatus(statusMessageResourceId)
        if (!didOpenCvNativeLibraryLoad) {
            cameraStatusTextView.text = getString(R.string.status_with_opencv_failure, cameraStatusTextView.text)
        }
    }

    private fun showCameraStatus(
        messageResourceId: Int,
        actionLabelResourceId: Int? = null,
        onActionButtonClick: (() -> Unit)? = null,
    ) {
        cameraStatusTextView.setText(messageResourceId)
        if (actionLabelResourceId == null) {
            cameraStatusActionButton.visibility = View.GONE
            cameraStatusActionButton.setOnClickListener(null)
        } else {
            cameraStatusActionButton.setText(actionLabelResourceId)
            cameraStatusActionButton.setOnClickListener { onActionButtonClick?.invoke() }
            cameraStatusActionButton.visibility = View.VISIBLE
        }
    }

    private fun createCameraPreviewWithStatusOverlay(): FrameLayout {
        cameraStatusTextView = TextView(this).apply { setTextColor(Color.WHITE) }
        cameraStatusActionButton = Button(this).apply { visibility = View.GONE }
        scanVolumeInstructionsTextView = TextView(this).apply {
            setTextColor(Color.WHITE)
            visibility = View.GONE
        }
        scanProgressTextView = TextView(this).apply {
            setTextColor(Color.WHITE)
            visibility = View.GONE
        }
        scanCaptureActionButton = Button(this).apply {
            visibility = View.GONE
            ScanUi.styleButton(this, primary = true)
            setOnClickListener { queueStartOrFinishScan() }
        }
        adjustScanBoxButton = Button(this).apply {
            ScanUi.styleButton(this)
            setOnClickListener {
                areScanBoxControlsOpen = !areScanBoxControlsOpen
                updateScanCaptureControls()
            }
        }
        val homeButton = Button(this).apply {
            setText(R.string.home)
            ScanUi.styleButton(this)
            setOnClickListener { requestReturnHome() }
        }
        retryFixtureSaveButton = Button(this).apply {
            setText(R.string.retry_scan_fixture_save)
            visibility = View.GONE
            setOnClickListener { retrySavingCompletedScanFixture() }
        }
        cameraStatusSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(cameraStatusTextView)
            addView(cameraStatusActionButton)
        }
        val statusPanelPaddingPixels = ScanUi.dp(this, 16)
        val cameraStatusPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ScanUi.roundedBackground(context, 0xEF0F1718.toInt(), 18)
            setPadding(
                statusPanelPaddingPixels,
                statusPanelPaddingPixels,
                statusPanelPaddingPixels,
                statusPanelPaddingPixels,
            )
            addView(cameraStatusSection)
            addView(scanVolumeInstructionsTextView)
            addView(adjustScanBoxButton)
            scanVolumeSizeControls.attachTo(this)
            addView(scanProgressTextView)
            scanModelControls.attachTo(this)
            addView(retryFixtureSaveButton)
            addView(scanCaptureActionButton)
        }
        return FrameLayout(this).apply {
            addView(cameraPreviewSurface, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(cameraStatusPanel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            addView(homeButton, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                topMargin = ScanUi.dp(context, 12)
                marginStart = ScanUi.dp(context, 12)
            })
        }
    }

    private sealed interface ScanFixtureSaveStatus {
        data object Saving : ScanFixtureSaveStatus
        data class Saved(val directoryName: String) : ScanFixtureSaveStatus
        data class Failed(val completedScan: CapturedScan) : ScanFixtureSaveStatus
    }

    companion object {
        internal const val EXTRA_SAVED_SCAN_NAME = "saved_scan_name"
        const val TAG = "ScanActivity"
        const val CAMERA_PERMISSION_REQUEST_CODE = 1
        const val CAMERA_PERMISSION_REQUESTED_STATE_KEY = "camera_permission_requested"
        const val SCAN_VOLUME_SIZE_STATE_KEY = "scan_volume_size_centimetres"
    }
}
