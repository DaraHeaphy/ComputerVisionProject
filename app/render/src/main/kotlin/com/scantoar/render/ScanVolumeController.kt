package com.scantoar.render

import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.scantoar.shared.ScanVolume
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The box the user places around the object before scanning. Its bottom centre sits on the
 * tapped surface; in its own frame x and z run from -size/2 to +size/2 and y from 0 to size.
 * Placement runs on the GL thread; resizing and removing may come from the UI thread, so changes to the anchor
 * are serialised to stop a remove and a place from racing and leaving an anchor that is never detached.
 */
class ScanVolumeController {
    private val anchorChangeLock = Any()

    @Volatile
    var scanVolumeAnchor: Anchor? = null
        private set

    @Volatile
    private var scanVolumeSizeMetresXyz = floatArrayOf(DEFAULT_EDGE_METRES, DEFAULT_EDGE_METRES, DEFAULT_EDGE_METRES)

    @Volatile
    var isLockedForScanning: Boolean = false

    val scanVolumeSizeMetres: FloatArray get() = scanVolumeSizeMetresXyz.copyOf()

    /** Returns false, leaving the box where it was, unless the tap hit an upward-facing surface while unlocked. */
    fun placeScanVolumeAtTap(tapHitResult: HitResult, arCamera: Camera, arSession: Session): Boolean {
        if (isLockedForScanning) return false
        val tappedPlane = tapHitResult.trackable as? Plane ?: return false
        if (tappedPlane.type != Plane.Type.HORIZONTAL_UPWARD_FACING) return false
        if (!tappedPlane.isPoseInPolygon(tapHitResult.hitPose)) return false

        val tappedPointInWorld = tapHitResult.hitPose.translation
        val cameraPositionInWorld = arCamera.pose.translation
        // Turning only about world Y (straight up in ARCore) keeps the box's own Y axis vertical.
        val yawFacingCameraRadians = atan2(
            cameraPositionInWorld[0] - tappedPointInWorld[0],
            cameraPositionInWorld[2] - tappedPointInWorld[2],
        )
        // Quaternion (x, y, z, w) for a rotation by angle a about the Y axis: (0, sin(a/2), 0, cos(a/2)).
        val rotationAboutWorldY = floatArrayOf(0f, sin(yawFacingCameraRadians / 2), 0f, cos(yawFacingCameraRadians / 2))

        synchronized(anchorChangeLock) {
            if (isLockedForScanning) return false
            scanVolumeAnchor?.detach()
            scanVolumeAnchor = arSession.createAnchor(Pose(tappedPointInWorld, rotationAboutWorldY))
        }
        return true
    }

    fun resizeScanVolume(widthXMetres: Float, heightYMetres: Float, depthZMetres: Float) {
        if (isLockedForScanning) return
        scanVolumeSizeMetresXyz = floatArrayOf(
            widthXMetres.coerceIn(MINIMUM_EDGE_METRES, MAXIMUM_EDGE_METRES),
            heightYMetres.coerceIn(MINIMUM_EDGE_METRES, MAXIMUM_EDGE_METRES),
            depthZMetres.coerceIn(MINIMUM_EDGE_METRES, MAXIMUM_EDGE_METRES),
        )
    }

    fun removeScanVolume() {
        synchronized(anchorChangeLock) {
            if (isLockedForScanning) return
            scanVolumeAnchor?.detach()
            scanVolumeAnchor = null
        }
    }

    /** Null when no box is placed or ARCore is not currently tracking its anchor. */
    fun createScanVolumeForReconstruction(): ScanVolume? {
        val anchor = scanVolumeAnchor ?: return null
        if (anchor.trackingState != TrackingState.TRACKING) return null
        val worldFromScanVolumeColumnMajor = FloatArray(16)
        anchor.pose.toMatrix(worldFromScanVolumeColumnMajor, 0)
        return ScanVolume(worldFromObject = worldFromScanVolumeColumnMajor, sizeMetres = scanVolumeSizeMetres)
    }

    companion object {
        const val DEFAULT_EDGE_METRES = 0.5f
        const val MINIMUM_EDGE_METRES = 0.1f
        const val MAXIMUM_EDGE_METRES = 1.5f
    }
}
