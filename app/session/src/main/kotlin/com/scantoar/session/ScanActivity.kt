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
import kotlin.math.roundToInt
import org.opencv.android.OpenCVLoader

class ScanActivity : Activity() {
    private lateinit var sessionController: ArSessionController
    private lateinit var cameraRenderer: ArCameraRenderer
    private lateinit var cameraSurface: GLSurfaceView
    private lateinit var statusText: TextView
    private lateinit var statusAction: Button

    private val openCvAvailable by lazy { OpenCVLoader.initLocal() }
    private var activityResumed = false
    private var cameraSurfaceResumed = false
    private var cameraPermissionRequested = false
    private var lastTrackingState: TrackingState? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraPermissionRequested = savedInstanceState?.getBoolean(CAMERA_PERMISSION_REQUESTED) == true
        sessionController = ArSessionController(this)
        cameraSurface = GLSurfaceView(this)
        cameraRenderer = ArCameraRenderer(
            sessionController = sessionController,
            displayRotation = { cameraSurface.display?.rotation ?: Surface.ROTATION_0 },
            onFrame = ::updateTrackingStatus,
            onCameraUnavailable = ::handleCameraLost,
        )
        cameraSurface.setEGLContextClientVersion(2)
        cameraSurface.setRenderer(cameraRenderer)
        cameraSurface.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        setContentView(createCameraScreen())
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        startCameraIfPermitted()
    }

    override fun onPause() {
        activityResumed = false
        pauseCamera()
        super.onPause()
    }

    override fun onDestroy() {
        sessionController.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(CAMERA_PERMISSION_REQUESTED, cameraPermissionRequested)
        super.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION_REQUEST) startCameraIfPermitted()
    }

    private fun startCameraIfPermitted() {
        if (!activityResumed || cameraSurfaceResumed) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            showCameraPermissionAction()
            return
        }

        try {
            if (!sessionController.resume()) {
                showStatus(R.string.waiting_for_arcore)
                return
            }
        } catch (exception: UnavailableDeviceNotCompatibleException) {
            Log.w(TAG, "ARCore device unsupported", exception)
            showStatus(R.string.arcore_device_unsupported)
            return
        } catch (exception: UnavailableException) {
            showArCoreUnavailable(exception)
            return
        } catch (exception: FatalException) {
            showArCoreUnavailable(exception)
            return
        } catch (exception: CameraNotAvailableException) {
            showCameraUnavailable(exception)
            return
        } catch (_: SecurityException) {
            showCameraPermissionAction()
            return
        }

        showTrackingStatus(R.string.starting_camera)
        cameraSurface.queueEvent {
            lastTrackingState = null
            cameraRenderer.resetForResume()
        }
        cameraSurfaceResumed = true
        cameraSurface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        cameraSurface.onResume()
    }

    private fun pauseCamera() {
        cameraSurfaceResumed = false
        // Stop frame updates before pausing the native session they use.
        cameraSurface.onPause()
        sessionController.pause()
    }

    private fun showCameraPermissionAction() {
        val permissionNeedsSettings = cameraPermissionRequested &&
            !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        if (permissionNeedsSettings) {
            showStatus(R.string.camera_permission_required, R.string.open_settings) {
                val appSettings = Uri.fromParts("package", packageName, null)
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appSettings))
            }
            return
        }

        showStatus(R.string.camera_permission_required, R.string.allow_camera) {
            cameraPermissionRequested = true
            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_PERMISSION_REQUEST)
        }
    }

    private fun updateTrackingStatus(frame: Frame) {
        val trackingState = frame.camera.trackingState
        if (trackingState == lastTrackingState) return
        lastTrackingState = trackingState

        val status = when (trackingState) {
            TrackingState.TRACKING -> R.string.tracking_ready
            TrackingState.PAUSED -> R.string.tracking_paused
            TrackingState.STOPPED -> R.string.tracking_stopped
        }
        runOnUiThread {
            if (cameraSurfaceResumed) showTrackingStatus(status)
        }
    }

    private fun handleCameraLost(exception: CameraNotAvailableException) {
        runOnUiThread {
            if (!cameraSurfaceResumed) return@runOnUiThread
            pauseCamera()
            showCameraUnavailable(exception)
        }
    }

    private fun showCameraUnavailable(exception: CameraNotAvailableException) {
        Log.w(TAG, "ARCore camera unavailable", exception)
        showStatus(R.string.camera_unavailable, R.string.retry_camera, ::startCameraIfPermitted)
    }

    private fun showArCoreUnavailable(exception: Exception) {
        Log.w(TAG, "ARCore unavailable", exception)
        showStatus(R.string.arcore_unavailable)
    }

    private fun showTrackingStatus(status: Int) {
        showStatus(status)
        if (!openCvAvailable) {
            statusText.text = getString(R.string.status_with_opencv_failure, statusText.text)
        }
    }

    private fun showStatus(
        message: Int,
        actionLabel: Int? = null,
        action: (() -> Unit)? = null,
    ) {
        statusText.setText(message)
        if (actionLabel == null) {
            statusAction.visibility = View.GONE
            statusAction.setOnClickListener(null)
        } else {
            statusAction.setText(actionLabel)
            statusAction.setOnClickListener { action?.invoke() }
            statusAction.visibility = View.VISIBLE
        }
    }

    private fun createCameraScreen(): FrameLayout {
        statusText = TextView(this).apply { setTextColor(Color.WHITE) }
        statusAction = Button(this).apply { visibility = View.GONE }
        val panelPadding = (16 * resources.displayMetrics.density).roundToInt()
        val statusPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xD9000000.toInt())
            setPadding(panelPadding, panelPadding, panelPadding, panelPadding)
            addView(statusText)
            addView(statusAction)
        }
        return FrameLayout(this).apply {
            addView(cameraSurface, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(statusPanel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        }
    }

    private companion object {
        const val TAG = "ScanActivity"
        const val CAMERA_PERMISSION_REQUEST = 1
        const val CAMERA_PERMISSION_REQUESTED = "camera_permission_requested"
    }
}
