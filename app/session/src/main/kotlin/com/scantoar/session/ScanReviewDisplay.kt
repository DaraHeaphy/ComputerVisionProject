package com.scantoar.session

import com.scantoar.R
import com.scantoar.shared.ScannedModel
import com.scantoar.storage.SavedScan

/** The ways a reconstructed scan can be shown: SfM points only, SfM plus fused depth points, the depth surface mesh, or all points of a scan without a report. */
internal enum class ScanReviewView(val title: Int) {
    SFM(R.string.scan_view_sfm),
    FUSED(R.string.scan_view_fused),
    SURFACE(R.string.scan_view_surface),
    POINTS(R.string.scan_view_points),
}

/**
 * What the renderer should show for the reviewed scan.
 *
 * @property drawSurface draw the triangle mesh instead of points.
 * @property pointLimit draw only the first n points (the SfM points come first), or null for all.
 * @property placeInCamera anchor the model in the AR scene instead of the off-camera preview.
 */
internal data class ScanReviewDisplay(
    val model: ScannedModel,
    val drawSurface: Boolean,
    val pointLimit: Int?,
    val placeInCamera: Boolean,
)

/** The number of SfM points at the start of the vertex array, or null if the report is missing or implausible. */
internal fun SavedScan.sparsePointCount(): Int? =
    reconstructionReport?.sparsePoints?.takeIf { it in 1..model.vertices.size / 3 }

/** The review views this scan has data for. */
internal fun SavedScan.availableReviewViews(): List<ScanReviewView> = buildList {
    val sparsePoints = sparsePointCount()
    add(if (sparsePoints == null) ScanReviewView.POINTS else ScanReviewView.SFM)
    if (sparsePoints != null && sparsePoints < model.vertices.size / 3) add(ScanReviewView.FUSED)
    if (model.indices?.isNotEmpty() == true) add(ScanReviewView.SURFACE)
}
