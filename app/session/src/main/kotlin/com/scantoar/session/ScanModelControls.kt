package com.scantoar.session

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.LinearLayout
import android.widget.TextView
import com.scantoar.R
import com.scantoar.capture.CapturedScan
import com.scantoar.fusion.SfmReconstructor
import com.scantoar.sfm.frontend.FrontEndParameters
import com.scantoar.sfm.frontend.OpenCvFrontEnd
import com.scantoar.storage.SavedScan
import com.scantoar.storage.SavedScanStore
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import kotlin.math.roundToInt

internal class ScanModelControls(
    private val activity: Activity,
    private val showReview: (ScanReviewDisplay?) -> Unit,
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
        ScanUi.styleButton(this, primary = true)
        setOnClickListener { askForScanName() }
    }
    private val workingProgress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        visibility = View.GONE
        max = 100
    }
    private val viewSelector = LinearLayout(activity)
    private val viewButtons = ScanReviewView.entries.associateWith { reviewView ->
        Button(activity).apply {
            setText(reviewView.title)
            ScanUi.styleButton(this)
            setOnClickListener {
                selectedView = reviewView
                updateReviewDisplay()
                updateButtons()
            }
            viewSelector.addView(this, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
    }
    private val placeModelButton = Button(activity).apply {
        ScanUi.styleButton(this, primary = true)
        setOnClickListener {
            isPlacingModel = !isPlacingModel
            updateReviewDisplay()
            onControlsChanged()
        }
    }
    private val detailsButton = Button(activity).apply {
        setText(R.string.scan_details)
        ScanUi.styleButton(this)
        setOnClickListener { showScanDetails() }
    }
    private val returnToScanButton = Button(activity).apply {
        setText(R.string.return_to_scan)
        ScanUi.styleButton(this)
        setOnClickListener { returnToScan() }
    }

    private var displayedScan: SavedScan? = null
    private var selectedView = ScanReviewView.POINTS
    var isPlacingModel = false
        private set
    private var displayedScanIsSaved = false
    private var closed = false
    var isBusy = false
        private set
    val isShowingModel: Boolean get() = displayedScan != null
    val hasUnsavedModel: Boolean get() = isShowingModel && !displayedScanIsSaved

    fun attachTo(statusPanel: LinearLayout) {
        statusPanel.addView(modelStatus)
        statusPanel.addView(workingProgress)
        statusPanel.addView(viewSelector)
        statusPanel.addView(LinearLayout(activity).apply {
            addView(saveModelButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(placeModelButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        })
        statusPanel.addView(LinearLayout(activity).apply {
            addView(detailsButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(returnToScanButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        })
    }

    fun updateButtons() {
        val availableViews = displayedScan?.availableReviewViews().orEmpty()
        viewSelector.visibility = if (availableViews.size > 1) View.VISIBLE else View.GONE
        viewButtons.forEach { (reviewView, button) ->
            button.visibility = if (reviewView in availableViews) View.VISIBLE else View.GONE
            button.isEnabled = !isBusy && selectedView != reviewView
            button.isSelected = selectedView == reviewView
            button.alpha = if (selectedView == reviewView) 1f else 0.72f
            button.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (selectedView == reviewView) ScanUi.ACCENT else ScanUi.BUTTON_BACKGROUND,
            )
            button.setTextColor(if (selectedView == reviewView) ScanUi.BACKGROUND else Color.WHITE)
        }
        saveModelButton.visibility = if (isShowingModel && !displayedScanIsSaved) View.VISIBLE else View.GONE
        saveModelButton.isEnabled = !isBusy
        placeModelButton.visibility = if (isShowingModel) View.VISIBLE else View.GONE
        placeModelButton.isEnabled = !isBusy
        placeModelButton.setText(if (isPlacingModel) R.string.review_model else R.string.place_model_in_ar)
        detailsButton.visibility = if (isShowingModel) View.VISIBLE else View.GONE
        detailsButton.isEnabled = !isBusy
        returnToScanButton.visibility = if (isShowingModel) View.VISIBLE else View.GONE
        returnToScanButton.isEnabled = !isBusy
        workingProgress.visibility = if (isBusy) View.VISIBLE else View.GONE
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
            displayScan(reconstructedScan, savedName = null)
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
        val message = when (stage) {
            SfmReconstructor.STAGE_MATCH -> R.string.progress_matching
            SfmReconstructor.STAGE_DEPTH -> R.string.progress_depth
            SfmReconstructor.STAGE_VALIDATE -> R.string.progress_finishing
            else -> R.string.progress_building
        }
        activity.runOnUiThread {
            if (closed) return@runOnUiThread
            workingProgress.isIndeterminate = stage != SfmReconstructor.STAGE_MATCH && stage != SfmReconstructor.STAGE_DEPTH
            if (!workingProgress.isIndeterminate) workingProgress.progress = percent
            showStatus(
                if (workingProgress.isIndeterminate) activity.getString(message)
                else activity.getString(R.string.reconstruction_progress, activity.getString(message), percent),
            )
        }
    }

    private fun askForScanName() {
        val scanToSave = displayedScan ?: return
        val defaultName = formatScanDate(scanToSave)
        val nameInput = EditText(activity).apply {
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(32))
            setText(activity.getString(R.string.default_scan_name, defaultName))
            selectAll()
        }
        val padding = ScanUi.dp(activity, 24)
        val inputPanel = LinearLayout(activity).apply {
            setPadding(padding, 0, padding, 0)
            addView(nameInput, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.name_scan)
            .setView(inputPanel)
            .setPositiveButton(R.string.save_model, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create().apply {
                setOnShowListener {
                    getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val scanName = nameInput.text.toString().trim()
                        when {
                            scanName.isEmpty() -> nameInput.error = activity.getString(R.string.scan_name_required)
                            scanName.toByteArray(Charsets.UTF_8).size > 60 ->
                                nameInput.error = activity.getString(R.string.scan_name_too_long)
                            else -> {
                                dismiss()
                                saveDisplayedModel(scanToSave, scanName)
                            }
                        }
                    }
                }
            }.show()
    }

    private fun saveDisplayedModel(scanToSave: SavedScan, requestedName: String) {
        runModelTask(R.string.saving_model, R.string.model_save_failed, {
            val existingNames = savedScanStore.listSavedScansNewestFirst().map { it.scanName }.toSet()
            val scanName = generateSequence(1) { it + 1 }
                .map { if (it == 1) requestedName else "$requestedName ($it)" }
                .first { it !in existingNames }
            savedScanStore.saveScan(scanName, scanToSave)
            scanName
        }) { scanName ->
            displayScan(scanToSave, scanName)
        }
    }

    fun loadSavedModel(scanName: String) {
        runModelTask(R.string.loading_models, R.string.model_load_failed, {
            savedScanStore.loadScan(scanName)
        }) { loadedScan ->
            displayScan(loadedScan, scanName)
        }
    }

    private fun displayScan(savedScan: SavedScan, savedName: String?) {
        if (displayedScan !== savedScan) {
            selectedView = savedScan.availableReviewViews().last()
            isPlacingModel = false
        }
        displayedScan = savedScan
        displayedScanIsSaved = savedName != null
        updateReviewDisplay()
        val reviewTitle = if (savedName == null) activity.getString(R.string.scan_review_title)
        else ScanUi.displayScanName(activity, savedName, formatScanDate(savedScan))
        showStatus(reviewTitle)
    }

    private fun formatScanDate(scan: SavedScan): String =
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(scan.createdAtEpochMilliseconds))

    private fun updateReviewDisplay() {
        val scan = displayedScan ?: return
        showReview(
            ScanReviewDisplay(
                model = scan.model,
                drawSurface = selectedView == ScanReviewView.SURFACE,
                pointLimit = scan.sparsePointCount().takeIf { selectedView == ScanReviewView.SFM },
                placeInCamera = isPlacingModel,
            ),
        )
    }

    private fun showScanDetails() {
        val scan = displayedScan ?: return
        val pointCount = scan.model.vertices.size / 3
        val report = scan.reconstructionReport
        val totalSummary = if (report == null) {
            activity.getString(R.string.model_point_count, pointCount)
        } else {
            activity.getString(
                R.string.model_report, pointCount, report.poseSource.name,
                report.registeredKeyframes, report.totalKeyframes, report.meanReprojectionErrorPx, report.processingMs,
            )
        }
        val details = buildList {
            add(totalSummary)
            scan.sparsePointCount()?.let {
                add(activity.getString(R.string.sfm_point_count, it))
                add(activity.getString(R.string.model_depth_point_count, pointCount - it))
            }
            val triangleIndices = scan.model.indices
            add(
                if (triangleIndices == null) activity.getString(R.string.no_surface_in_scan)
                else activity.getString(R.string.model_triangle_count, triangleIndices.size / 3),
            )
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.scan_details)
            .setMessage(details.joinToString("\n"))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun returnToScan() {
        if (hasUnsavedModel) {
            AlertDialog.Builder(activity).setTitle(R.string.discard_scan_title)
                .setMessage(R.string.discard_scan_message)
                .setPositiveButton(R.string.leave_scan) { _, _ -> closeReview() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            closeReview()
        }
    }

    private fun closeReview() {
        displayedScan = null
        displayedScanIsSaved = false
        isPlacingModel = false
        showReview(null)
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
        workingProgress.isIndeterminate = true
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
