package com.scantoar.session

import com.scantoar.R
import com.scantoar.shared.ScannedModel
import com.scantoar.storage.SavedScan

internal enum class ScanReviewView(val title: Int) {
    SFM(R.string.scan_view_sfm),
    FUSED(R.string.scan_view_fused),
    SURFACE(R.string.scan_view_surface),
    POINTS(R.string.scan_view_points),
}

internal data class ScanReviewDisplay(
    val model: ScannedModel,
    val drawSurface: Boolean,
    val pointLimit: Int?,
    val placeInCamera: Boolean,
)

internal fun SavedScan.sparsePointCount(): Int? =
    reconstructionReport?.sparsePoints?.takeIf { it in 1..model.vertices.size / 3 }

internal fun SavedScan.availableReviewViews(): List<ScanReviewView> = buildList {
    val sparsePoints = sparsePointCount()
    add(if (sparsePoints == null) ScanReviewView.POINTS else ScanReviewView.SFM)
    if (sparsePoints != null && sparsePoints < model.vertices.size / 3) add(ScanReviewView.FUSED)
    if (model.indices?.isNotEmpty() == true) add(ScanReviewView.SURFACE)
}
