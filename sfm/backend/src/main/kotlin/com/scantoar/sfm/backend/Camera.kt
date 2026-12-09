package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Intrinsics

data class Pixel(val u: Double, val v: Double)

// camera axes follow opencv: x right, y down, z forward
class PosedCamera(val intrinsics: Intrinsics, val cameraFromWorld: RigidTransform) {
    val centre: Vec3 by lazy { cameraFromWorld.inverse().translation }

    fun toCameraFrame(worldPoint: Vec3): Vec3 = cameraFromWorld.transform(worldPoint)

    fun projectOrNullIfBehind(worldPoint: Vec3): Pixel? {
        val p = toCameraFrame(worldPoint)
        if (p.z <= 1e-9) return null
        return Pixel(
            intrinsics.fx * p.x / p.z + intrinsics.cx,
            intrinsics.fy * p.y / p.z + intrinsics.cy,
        )
    }

    fun viewingRayThrough(pixel: Pixel): Vec3 {
        val n = intrinsics.toNormalisedCoordinates(pixel)
        return (cameraFromWorld.rotation.transpose() * Vec3(n.u, n.v, 1.0)).normalized()
    }
}

fun Intrinsics.toNormalisedCoordinates(pixel: Pixel) = Pixel((pixel.u - cx) / fx, (pixel.v - cy) / fy)

fun Intrinsics.meanFocalLength() = (fx + fy) / 2.0
