package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Intrinsics

/** An image position in pixels: [u] runs right and [v] runs down from the top-left corner. */
data class Pixel(val u: Double, val v: Double)

/**
 * A pinhole camera with a known pose, able to project world points and cast viewing rays.
 *
 * Camera axes follow OpenCV: x right, y down, z forward.
 *
 * @property cameraFromWorld maps world points into this camera's frame.
 */
class PosedCamera(val intrinsics: Intrinsics, val cameraFromWorld: RigidTransform) {
    /** The camera's optical centre in world coordinates. */
    val centre: Vec3 by lazy { cameraFromWorld.inverse().translation }

    /** Expresses [worldPoint] in this camera's coordinate frame. */
    fun toCameraFrame(worldPoint: Vec3): Vec3 = cameraFromWorld.transform(worldPoint)

    /** Projects [worldPoint] onto the image with the pinhole model, or returns null if it is not in front of the camera. */
    fun projectOrNullIfBehind(worldPoint: Vec3): Pixel? {
        val p = toCameraFrame(worldPoint)
        if (p.z <= 1e-9) return null
        return Pixel(
            intrinsics.fx * p.x / p.z + intrinsics.cx,
            intrinsics.fy * p.y / p.z + intrinsics.cy,
        )
    }

    /** Returns the unit direction, in world coordinates, of the ray from the camera centre through [pixel]. */
    fun viewingRayThrough(pixel: Pixel): Vec3 {
        val n = intrinsics.toNormalisedCoordinates(pixel)
        return (cameraFromWorld.rotation.transpose() * Vec3(n.u, n.v, 1.0)).normalized()
    }
}

/** Converts [pixel] to normalised image coordinates, i.e. the point on the z = 1 plane, by removing the focal length and principal point. */
fun Intrinsics.toNormalisedCoordinates(pixel: Pixel) = Pixel((pixel.u - cx) / fx, (pixel.v - cy) / fy)

/** The average of the horizontal and vertical focal lengths, in pixels. */
fun Intrinsics.meanFocalLength() = (fx + fy) / 2.0
