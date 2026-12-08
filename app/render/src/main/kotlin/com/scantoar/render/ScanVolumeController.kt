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
 * N4: the adjustable scan volume, the box the user places around the object to scan.
 *
 * A tap on a horizontal surface places the box with its bottom centre on the surface,
 * turned to face the camera. Sliders then change its size before scanning. This
 * replaces YOURNAME's fixed 0.5 m default from Y2.
 *
 * The box's own coordinate frame ("object-local", plan v3), in metres:
 *   x and z from -size/2 to +size/2 (centred), y from 0 to size (floor upwards), Y points up.
 *
 * THREADS: call [placeAt] on the GL thread (that is where the ARCore sample handles taps).
 * [setSize] may be called from the UI thread; @Volatile makes the change visible to both.
 */
class ScanVolumeController {
    /** ARCore anchor that keeps the box glued to the same real-world spot as tracking improves. */
    @Volatile var anchor: Anchor? = null
        private set

    @Volatile private var size = floatArrayOf(DEFAULT_SIZE, DEFAULT_SIZE, DEFAULT_SIZE)

    /** Set to true while scanning, so the box cannot move or change size under the capture. */
    @Volatile var locked: Boolean = false

    /** A copy, so callers cannot change our array behind our back. */
    val sizeMetres: FloatArray get() = size.copyOf()

    /** Places the box at a tap. Returns false (and does nothing) if the tap was not on a floor or table. */
    fun placeAt(hit: HitResult, camera: Camera, session: Session): Boolean {
        if (locked) return false
        val plane = hit.trackable as? Plane ?: return false // the tap hit something that is not a plane
        if (plane.type != Plane.Type.HORIZONTAL_UPWARD_FACING) return false // a wall or a ceiling
        if (!plane.isPoseInPolygon(hit.hitPose)) return false // outside the detected area of the plane

        val hitPoint = hit.hitPose.translation      // (x, y, z) in world metres
        val cameraPoint = camera.pose.translation

        // Turn the box only about the vertical axis ("yaw") so it faces the camera.
        // ARCore's world Y axis points straight up (against gravity), so a rotation about
        // world Y can never tilt the box: its own Y stays exactly vertical.
        // atan2(dx, dz) is the angle, seen from above, of the direction from the box to the camera.
        val yaw = atan2(cameraPoint[0] - hitPoint[0], cameraPoint[2] - hitPoint[2])

        // ARCore wants rotations as a quaternion (x, y, z, w). A rotation by angle a about a
        // unit axis (ax, ay, az) is the quaternion (ax*sin(a/2), ay*sin(a/2), az*sin(a/2), cos(a/2)).
        // Our axis is Y = (0, 1, 0), which gives:
        val rotation = floatArrayOf(0f, sin(yaw / 2), 0f, cos(yaw / 2))

        anchor?.detach() // ARCore keeps tracking anchors until they are detached, so free the old one
        anchor = session.createAnchor(Pose(hitPoint, rotation))
        return true
    }

    /** Sets the box size in metres, clamped to [MIN_SIZE]..[MAX_SIZE]. Ignored while locked. */
    fun setSize(widthX: Float, heightY: Float, depthZ: Float) {
        if (locked) return
        size = floatArrayOf(
            widthX.coerceIn(MIN_SIZE, MAX_SIZE),
            heightY.coerceIn(MIN_SIZE, MAX_SIZE),
            depthZ.coerceIn(MIN_SIZE, MAX_SIZE),
        )
    }

    fun clear() {
        if (locked) return
        anchor?.detach()
        anchor = null
    }

    /**
     * The [ScanVolume] handed to the Reconstructor, or null if no box is placed or ARCore
     * has lost track of the anchor (its pose would be out of date).
     *
     * worldFromObject is a 4x4 matrix in COLUMN-MAJOR order (the OpenGL convention): the
     * 16 numbers are stored column by column, so the translation is in elements 12, 13, 14.
     * Pose.toMatrix already writes it that way.
     */
    fun toScanVolume(): ScanVolume? {
        val a = anchor ?: return null
        if (a.trackingState != TrackingState.TRACKING) return null
        val worldFromObject = FloatArray(16)
        a.pose.toMatrix(worldFromObject, 0)
        return ScanVolume(worldFromObject, sizeMetres)
    }

    companion object {
        const val DEFAULT_SIZE = 0.5f
        const val MIN_SIZE = 0.1f
        const val MAX_SIZE = 1.5f
    }
}
