package com.scantoar.session

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.scantoar.R
import com.scantoar.capture.CapturedScan
import com.scantoar.fusion.SfmReconstructor
import com.scantoar.sfm.frontend.FrontEndParameters
import com.scantoar.sfm.frontend.OpenCvFrontEnd
import com.scantoar.shared.ScannedModel
import com.scantoar.storage.SavedScan
import com.scantoar.storage.SavedScanStore
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.roundToInt

internal class ScanModelControls(
    private val activity: Activity,
    private val showModelInCamera: (ScannedModel?, Boolean) -> Unit,
    private val onControlsChanged: () -> Unit,
) {
    private val modelWorker = Executors.newSingleThreadExecutor()
    private val savedScanStore = SavedScanStore(File(activity.filesDir, "models"))
    private val modelStatus = TextView(activity).apply {
        setTextColor(Color.WHITE)
        visibility = View.GONE
    }
    private val saveModelButton = Button(activity).apply {
        setText(R.string.save_model)
        setOnClickListener { saveDisplayedModel() }
    }
    private val openModelButton = Button(activity).apply {
        setText(R.string.open_saved_model)
        setOnClickListener { chooseSavedModel() }
    }
    private val toggleSurfaceButton = Button(activity).apply {
        setOnClickListener { toggleSurfaceDisplay() }
    }
    private val returnToScanButton = Button(activity).apply {
        setText(R.string.return_to_scan)
        setOnClickListener { returnToScan() }
    }

    private var displayedScan: SavedScan? = null
    private var showSurfaceMesh = true
    private var displayedScanIsSaved = false
    private var closed = false
    var isBusy = false
        private set
    val isShowingModel: Boolean get() = displayedScan != null

    fun attachTo(statusPanel: LinearLayout) {
        statusPanel.addView(modelStatus)
        statusPanel.addView(toggleSurfaceButton)
        statusPanel.addView(saveModelButton)
        statusPanel.addView(openModelButton)
        statusPanel.addView(returnToScanButton)
    }

    fun updateButtons(canOpenSavedModels: Boolean) {
        saveModelButton.visibility = if (isShowingModel && !displayedScanIsSaved) View.VISIBLE else View.GONE
        saveModelButton.isEnabled = !isBusy
        toggleSurfaceButton.visibility = if (displayedScan?.model?.indices != null) View.VISIBLE else View.GONE
        toggleSurfaceButton.isEnabled = !isBusy
        toggleSurfaceButton.setText(if (showSurfaceMesh) R.string.show_point_cloud else R.string.show_surface_mesh)
        openModelButton.visibility = if (canOpenSavedModels) View.VISIBLE else View.GONE
        openModelButton.isEnabled = !isBusy
        returnToScanButton.visibility = if (isShowingModel) View.VISIBLE else View.GONE
        returnToScanButton.isEnabled = !isBusy
    }

    fun reconstruct(completedScan: CapturedScan, isOpenCvReady: Boolean) {
        if (!isOpenCvReady) {
            showStatus(activity.getString(R.string.model_requires_opencv))
            return
        }
        runModelTask(R.string.reconstructing_model, R.string.reconstruction_failed, {
            val frontEnd = OpenCvFrontEnd(FrontEndParameters(maximumOrbKeypointsPerImage = 10_000))
            val reconstructor = SfmReconstructor(frontEnd = { keyframes ->
                frontEnd.matchKeyframesWithStatistics(keyframes) { fraction ->
                    postReconstructionProgress(SfmReconstructor.STAGE_MATCH, fraction)
                }.verifiedPairs
            })
            val reconstruction = reconstructor.reconstructWithDiagnostics(
                completedScan.keyframesInCaptureOrder,
                completedScan.scanVolume,
                ::postReconstructionProgress,
            )
            val capturedDepthKeyframes = completedScan.keyframesInCaptureOrder.count { it.depth != null }
            val diagnostics = reconstruction.diagnostics
            Log.i(
                "ScanModelControls",
                "Depth keyframes captured: $capturedDepthKeyframes; fused: ${diagnostics.depthKeyframesUsed}; " +
                    "depth points added: ${diagnostics.densePoints}",
            )
            SavedScan(reconstruction.result, System.currentTimeMillis())
        }) { reconstructedScan ->
            displayScan(reconstructedScan, isSaved = false)
        }
    }

    fun clearStatusForNewScan() {
        modelStatus.visibility = View.GONE
    }

    fun close() {
        closed = true
        modelWorker.shutdownNow()
    }

    private fun postReconstructionProgress(stage: String, fraction: Float) {
        val percent = (fraction.coerceIn(0f, 1f) * 100).roundToInt()
        activity.runOnUiThread {
            if (!closed) showStatus(activity.getString(R.string.reconstruction_progress, stage, percent))
        }
    }

    private fun saveDisplayedModel() {
        val scanToSave = displayedScan ?: return
        val scanName = "Scan ${scanToSave.createdAtEpochMilliseconds}-${UUID.randomUUID().toString().take(8)}"
        runModelTask(R.string.saving_model, R.string.model_save_failed, {
            savedScanStore.saveScan(scanName, scanToSave)
        }) {
            displayScan(scanToSave, isSaved = true)
        }
    }

    private fun chooseSavedModel() {
        runModelTask(R.string.loading_models, R.string.model_load_failed, {
            savedScanStore.listSavedScansNewestFirst().map { it.scanName }
        }) { savedScanNames ->
            restoreDisplayedScanStatus()
            if (savedScanNames.isEmpty()) {
                AlertDialog.Builder(activity).setMessage(R.string.no_saved_models)
                    .setPositiveButton(android.R.string.ok, null).show()
            } else {
                AlertDialog.Builder(activity)
                    .setTitle(R.string.open_saved_model)
                    .setItems(savedScanNames.toTypedArray()) { _, selectedIndex ->
                        loadSavedModel(savedScanNames[selectedIndex])
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun loadSavedModel(scanName: String) {
        runModelTask(R.string.loading_models, R.string.model_load_failed, {
            savedScanStore.loadScan(scanName)
        }) { loadedScan ->
            displayScan(loadedScan, isSaved = true)
        }
    }

    private fun displayScan(savedScan: SavedScan, isSaved: Boolean) {
        if (displayedScan !== savedScan) showSurfaceMesh = true
        displayedScan = savedScan
        displayedScanIsSaved = isSaved
        showModelInCamera(savedScan.model, showSurfaceMesh)
        restoreDisplayedScanStatus()
    }

    private fun toggleSurfaceDisplay() {
        val model = displayedScan?.model ?: return
        showSurfaceMesh = !showSurfaceMesh
        showModelInCamera(model, showSurfaceMesh)
        onControlsChanged()
    }

    private fun restoreDisplayedScanStatus() {
        val scan = displayedScan
        if (scan == null) {
            clearStatusForNewScan()
            return
        }
        val pointCount = scan.model.vertices.size / 3
        val savedStatus = if (displayedScanIsSaved) activity.getString(R.string.model_saved) else ""
        val report = scan.reconstructionReport
        val modelSummary = if (report == null) {
            activity.getString(R.string.model_point_count, pointCount)
        } else {
            activity.getString(
                R.string.model_report, pointCount, report.poseSource.name,
                report.registeredKeyframes, report.totalKeyframes, report.meanReprojectionErrorPx, report.processingMs,
            )
        }
        val depthPointCount = report?.let { pointCount - it.sparsePoints } ?: 0
        val depthSummary = if (depthPointCount > 0) {
            activity.getString(R.string.model_depth_point_count, depthPointCount)
        } else {
            ""
        }
        val surfaceSummary = scan.model.indices?.let { activity.getString(R.string.model_triangle_count, it.size / 3) }
        showStatus(listOfNotNull(modelSummary, depthSummary, surfaceSummary, savedStatus)
            .filter { it.isNotEmpty() }.joinToString("\n"))
    }

    private fun returnToScan() {
        displayedScan = null
        displayedScanIsSaved = false
        showModelInCamera(null, showSurfaceMesh)
        clearStatusForNewScan()
        onControlsChanged()
    }

    private fun <Output> runModelTask(
        progressMessage: Int,
        failureMessage: Int,
        work: () -> Output,
        onSuccess: (Output) -> Unit,
    ) {
        if (closed || isBusy) return
        isBusy = true
        showStatus(activity.getString(progressMessage))
        onControlsChanged()
        modelWorker.execute {
            val result = try {
                Result.success(work())
            } catch (failure: Exception) {
                Result.failure(failure)
            } catch (failure: LinkageError) {
                Result.failure(failure)
            }
            activity.runOnUiThread {
                if (closed) return@runOnUiThread
                isBusy = false
                result.fold(onSuccess, onFailure = { failure ->
                    Log.w("ScanModelControls", activity.getString(failureMessage), failure)
                    showStatus(activity.getString(failureMessage))
                })
                onControlsChanged()
            }
        }
    }

    private fun showStatus(message: String) {
        modelStatus.text = message
        modelStatus.visibility = View.VISIBLE
    }
}
