package com.scantoar.session

import com.google.ar.core.Anchor
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.ResourceExhaustedException
import com.scantoar.render.ScanVolumeController
import com.scantoar.shared.ScanVolume
import kotlin.math.cos
import kotlin.math.sin

internal data class ScanVolumeScreenPoint(val xPixels: Float, val yPixels: Float)

/** The renderer and placement commands use the same GL thread to access the anchor. */
internal class ScanVolumePlacement {
    private var scanVolumeAnchor: Anchor? = null
    private var scanVolumePlane: Plane? = null
    private var boxYawRadians = 0f
    var scanVolumeSizeMetres = FloatArray(3) { ScanVolumeController.DEFAULT_EDGE_METRES }
        private set
    private var pendingPlacementTap: ScanVolumeScreenPoint? = null
    private var pendingDragStart: ScanVolumeScreenPoint? = null
    private var dragPointer: ScanVolumeScreenPoint? = null
    private var shouldCommitDrag = false
    private var planeDrag: ScanVolumePlaneDrag? = null

    val anchorTrackingState: TrackingState?
        get() = scanVolumeAnchor?.trackingState

    fun queuePlacementTap(tap: ScanVolumeScreenPoint) {
        pendingPlacementTap = tap
    }

    fun clearPendingInteractions() {
        pendingPlacementTap = null
        cancelDrag()
    }

    fun queueDragStart(holdPoint: ScanVolumeScreenPoint) {
        cancelDrag()
        pendingDragStart = holdPoint
    }

    fun queueDragMove(pointer: ScanVolumeScreenPoint) {
        dragPointer = pointer
    }

    fun queueDragRelease(pointer: ScanVolumeScreenPoint) {
        dragPointer = pointer
        shouldCommitDrag = true
    }

    fun cancelDrag() {
        pendingDragStart = null
        dragPointer = null
        shouldCommitDrag = false
        planeDrag = null
    }

    /** Returns true after processing a release so the activity can unlock the scan controls. */
    fun updateDragOnTrackedPlane(frame: Frame, canMoveScanVolume: Boolean): Boolean {
        if (pendingDragStart == null && planeDrag == null && !shouldCommitDrag) return false
        val plane = scanVolumePlane?.let { it.subsumedBy ?: it }
        val worldFromAnchor = trackedWorldFromObjectPose()
        if (canMoveScanVolume && worldFromAnchor != null && plane?.trackingState == TrackingState.TRACKING) {
            pendingDragStart?.let { holdPoint ->
                planeDrag = ScanVolumePlaneDrag.begin(frame, plane, holdPoint, worldFromAnchor)
                pendingDragStart = null
            }
            dragPointer?.let { pointer -> planeDrag?.updatePreview(frame, plane, pointer, worldFromAnchor) }
            if (shouldCommitDrag) {
                planeDrag?.previewPose(worldFromAnchor)?.let { previewPose ->
                    if (plane.isPoseInPolygon(previewPose)) replaceAnchorOnPlane(plane, previewPose)
                }
            }
        }

        if (!shouldCommitDrag) return false
        cancelDrag()
        return true
    }

    fun resizeScanVolume(widthMetres: Float, heightMetres: Float, depthMetres: Float) {
        scanVolumeSizeMetres = floatArrayOf(widthMetres, heightMetres, depthMetres)
    }

    fun rotateScanVolume(deltaYawRadians: Float) {
        boxYawRadians += deltaYawRadians
    }

    fun placePendingTapOnHorizontalSurface(arCoreFrame: Frame, canPlaceScanVolume: Boolean): Boolean? {
        val tap = pendingPlacementTap ?: return null
        pendingPlacementTap = null
        return canPlaceScanVolume && placeOnHorizontalSurface(arCoreFrame, tap)
    }

    private fun placeOnHorizontalSurface(arCoreFrame: Frame, tap: ScanVolumeScreenPoint): Boolean {
        val surfaceHit = arCoreFrame.hitTest(tap.xPixels, tap.yPixels)
            .firstOrNull(::isHitInsideTrackedUpwardFacingPlane) ?: return false
        val plane = surfaceHit.trackable as? Plane ?: return false
        if (!replaceAnchorOnPlane(plane, surfaceHit.hitPose)) return false
        boxYawRadians = 0f
        return true
    }

    private fun replaceAnchorOnPlane(plane: Plane, worldFromObject: Pose): Boolean {
        val replacementAnchor = try {
            plane.createAnchor(worldFromObject)
        } catch (_: NotTrackingException) {
            return false
        } catch (_: ResourceExhaustedException) {
            return false
        }

        scanVolumeAnchor?.detach()
        scanVolumeAnchor = replacementAnchor
        scanVolumePlane = plane
        return true
    }

    fun trackedWorldFromObjectPose(): Pose? {
        val placedAnchor = scanVolumeAnchor ?: return null
        return if (placedAnchor.trackingState == TrackingState.TRACKING) placedAnchor.pose else null
    }

    fun trackedScanBoxPose(): Pose? {
        val worldFromAnchor = trackedWorldFromObjectPose() ?: return null
        return applyBoxYaw(planeDrag?.previewPose(worldFromAnchor) ?: worldFromAnchor)
    }

    fun snapshotTrackedScanVolume(): ScanVolume? {
        val worldFromObjectPose = trackedWorldFromObjectPose()?.let(::applyBoxYaw) ?: return null
        val worldFromObjectMatrix = FloatArray(16)
        worldFromObjectPose.toMatrix(worldFromObjectMatrix, 0)
        return ScanVolume(worldFromObjectMatrix, scanVolumeSizeMetres.copyOf())
    }

    private fun applyBoxYaw(basePose: Pose): Pose {
        val halfYaw = boxYawRadians / 2f
        return basePose.compose(Pose.makeRotation(0f, sin(halfYaw), 0f, cos(halfYaw)))
    }

    private fun isHitInsideTrackedUpwardFacingPlane(hit: HitResult): Boolean {
        val plane = hit.trackable as? Plane ?: return false
        return plane.trackingState == TrackingState.TRACKING &&
            plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
            plane.isPoseInPolygon(hit.hitPose)
    }
}
