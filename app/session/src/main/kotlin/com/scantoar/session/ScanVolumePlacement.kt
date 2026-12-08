package com.scantoar.session

import com.google.ar.core.Anchor
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.ResourceExhaustedException
import com.scantoar.shared.ScanVolume

internal const val DEFAULT_SCAN_VOLUME_EDGE_METRES = 0.5f

internal data class ScanVolumeTap(val xPixels: Float, val yPixels: Float)

/** The renderer and placement commands use the same GL thread to access the anchor. */
internal class ScanVolumePlacement {
    private var scanVolumeAnchor: Anchor? = null
    private var pendingPlacementTap: ScanVolumeTap? = null

    val anchorTrackingState: TrackingState?
        get() = scanVolumeAnchor?.trackingState

    fun queuePlacementTap(tap: ScanVolumeTap) {
        pendingPlacementTap = tap
    }

    fun clearPendingPlacementTap() {
        pendingPlacementTap = null
    }

    fun placePendingTapOnHorizontalSurface(arCoreFrame: Frame, canPlaceScanVolume: Boolean): Boolean? {
        val tap = pendingPlacementTap ?: return null
        pendingPlacementTap = null
        return canPlaceScanVolume && placeOnHorizontalSurface(arCoreFrame, tap)
    }

    private fun placeOnHorizontalSurface(arCoreFrame: Frame, tap: ScanVolumeTap): Boolean {
        val surfaceHit = arCoreFrame.hitTest(tap.xPixels, tap.yPixels)
            .firstOrNull(::isHitInsideTrackedUpwardFacingPlane) ?: return false
        val replacementAnchor = try {
            surfaceHit.createAnchor()
        } catch (_: NotTrackingException) {
            return false
        } catch (_: ResourceExhaustedException) {
            return false
        }

        scanVolumeAnchor?.detach()
        scanVolumeAnchor = replacementAnchor
        return true
    }

    fun trackedWorldFromObjectPose(): Pose? {
        val placedAnchor = scanVolumeAnchor ?: return null
        return if (placedAnchor.trackingState == TrackingState.TRACKING) placedAnchor.pose else null
    }

    fun snapshotTrackedScanVolume(): ScanVolume? {
        val worldFromObjectPose = trackedWorldFromObjectPose() ?: return null
        val worldFromObjectMatrix = FloatArray(16)
        worldFromObjectPose.toMatrix(worldFromObjectMatrix, 0)
        return ScanVolume(worldFromObjectMatrix, FloatArray(3) { DEFAULT_SCAN_VOLUME_EDGE_METRES })
    }

    private fun isHitInsideTrackedUpwardFacingPlane(hit: HitResult): Boolean {
        val plane = hit.trackable as? Plane ?: return false
        return plane.trackingState == TrackingState.TRACKING &&
            plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
            plane.isPoseInPolygon(hit.hitPose)
    }
}
