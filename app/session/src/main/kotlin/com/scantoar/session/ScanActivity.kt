package com.scantoar.session

import android.Manifest
import android.app.Activity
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
import com.scantoar.capture.KeyframeScanCapture
import com.scantoar.capture.KeyframeScanProgress
import kotlin.math.roundToInt
import org.opencv.android.OpenCVLoader

class ScanActivity : Activity() {
    private lateinit var arCoreSessionController: ArSessionController
    private lateinit var arCoreCameraRenderer: ArCameraRenderer
    private lateinit var cameraPreviewSurface: GLSurfaceView
    private lateinit var cameraStatusTextView: TextView
    private lateinit var cameraStatusActionButton: Button
    private lateinit var scanProgressTextView: TextView
    private lateinit var scanCaptureActionButton: Button

    private val keyframeScanCapture = KeyframeScanCapture()
    private val didOpenCvNativeLibraryLoad by lazy { OpenCVLoader.initLocal() }
    private var isScanActivityResumed = false
    private var isCameraPreviewResumed = false
    private var isCameraTrackingReady = false
    private var hasRequestedCameraPermission = false
    private var lastCameraTrackingStateReportedByGlThread: TrackingState? = null
    private var latestScanProgressFromGlThread: KeyframeScanProgress? = null
    private var isAwaitingScanCommandResult = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasRequestedCameraPermission = savedInstanceState?.getBoolean(CAMERA_PERMISSION_REQUESTED_STATE_KEY) == true
        arCoreSessionController = ArSessionController(this)
        cameraPreviewSurface = GLSurfaceView(this)
        arCoreCameraRenderer = ArCameraRenderer(
            sessionController = arCoreSessionController,
            displayRotation = { cameraPreviewSurface.display?.rotation ?: Surface.ROTATION_0 },
            onFrame = ::reportTrackingAndCaptureKeyframeOnGlThread,
            onCameraUnavailable = ::pauseCameraPreviewAfterCameraLoss,
        )
        cameraPreviewSurface.setEGLContextClientVersion(2)
        cameraPreviewSurface.setRenderer(arCoreCameraRenderer)
        cameraPreviewSurface.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        setContentView(createCameraPreviewWithStatusOverlay())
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
        arCoreSessionController.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(CAMERA_PERMISSION_REQUESTED_STATE_KEY, hasRequestedCameraPermission)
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
            arCoreCameraRenderer.resetForResume()
        }
        isCameraPreviewResumed = true
        cameraPreviewSurface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        cameraPreviewSurface.onResume()
    }

    private fun pauseCameraPreviewAndArCoreSession() {
        isCameraPreviewResumed = false
        isCameraTrackingReady = false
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

    private fun reportTrackingAndCaptureKeyframeOnGlThread(arCoreFrame: Frame) {
        postCameraTrackingStatusIfChanged(arCoreFrame.camera.trackingState)
        val updatedScanCaptureProgress = keyframeScanCapture.captureKeyframeIfCameraMoved(arCoreFrame) ?: return
        runOnUiThread { applyScanCaptureProgressToControls(updatedScanCaptureProgress) }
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

    private fun queueStartOrFinishScan() {
        if (!isCameraPreviewResumed || isAwaitingScanCommandResult) return
        val shouldFinishCurrentScan = latestScanProgressFromGlThread?.isCapturing == true
        if (!shouldFinishCurrentScan && !isCameraTrackingReady) return

        isAwaitingScanCommandResult = true
        updateScanCaptureControls()
        cameraPreviewSurface.queueEvent {
            val updatedScanCaptureProgress = if (shouldFinishCurrentScan) {
                keyframeScanCapture.finishScan()
            } else {
                keyframeScanCapture.startNewScan()
            }
            runOnUiThread {
                isAwaitingScanCommandResult = false
                applyScanCaptureProgressToControls(updatedScanCaptureProgress)
            }
        }
    }

    private fun applyScanCaptureProgressToControls(scanCaptureProgress: KeyframeScanProgress) {
        latestScanProgressFromGlThread = scanCaptureProgress
        updateScanCaptureControls()
    }

    private fun updateScanCaptureControls() {
        val scanCaptureProgress = latestScanProgressFromGlThread
        updateScanCaptureActionButton(scanCaptureProgress)
        updateScanProgressText(scanCaptureProgress)
    }

    private fun updateScanCaptureActionButton(scanCaptureProgress: KeyframeScanProgress?) {
        val isScanCapturing = scanCaptureProgress?.isCapturing == true
        val shouldShowScanCaptureAction = isCameraPreviewResumed && (isCameraTrackingReady || isScanCapturing)
        scanCaptureActionButton.visibility = if (shouldShowScanCaptureAction) View.VISIBLE else View.GONE
        scanCaptureActionButton.isEnabled = !isAwaitingScanCommandResult
        scanCaptureActionButton.setText(
            when {
                isScanCapturing -> R.string.finish_scan
                scanCaptureProgress == null -> R.string.start_scan
                else -> R.string.start_new_scan
            },
        )
    }

    private fun updateScanProgressText(scanCaptureProgress: KeyframeScanProgress?) {
        if (!isCameraPreviewResumed || scanCaptureProgress == null) {
            scanProgressTextView.visibility = View.GONE
            return
        }

        val scanProgressMessageResourceId = if (scanCaptureProgress.isCapturing) {
            R.string.scan_capture_progress
        } else {
            R.string.scan_capture_finished
        }
        scanProgressTextView.text = getString(scanProgressMessageResourceId, scanCaptureProgress.capturedKeyframeCount)
        scanProgressTextView.visibility = View.VISIBLE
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
        scanProgressTextView = TextView(this).apply {
            setTextColor(Color.WHITE)
            visibility = View.GONE
        }
        scanCaptureActionButton = Button(this).apply {
            visibility = View.GONE
            setOnClickListener { queueStartOrFinishScan() }
        }
        val statusPanelPaddingPixels = (16 * resources.displayMetrics.density).roundToInt()
        val cameraStatusPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xD9000000.toInt())
            setPadding(
                statusPanelPaddingPixels,
                statusPanelPaddingPixels,
                statusPanelPaddingPixels,
                statusPanelPaddingPixels,
            )
            addView(cameraStatusTextView)
            addView(cameraStatusActionButton)
            addView(scanProgressTextView)
            addView(scanCaptureActionButton)
        }
        return FrameLayout(this).apply {
            addView(cameraPreviewSurface, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(cameraStatusPanel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        }
    }

    private companion object {
        const val TAG = "ScanActivity"
        const val CAMERA_PERMISSION_REQUEST_CODE = 1
        const val CAMERA_PERMISSION_REQUESTED_STATE_KEY = "camera_permission_requested"
    }
}
