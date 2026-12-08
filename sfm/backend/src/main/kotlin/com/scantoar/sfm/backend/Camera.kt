package com.scantoar.sfm.backend

import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Intrinsics

// 2d pixel position
data class Pixel(val u: Double, val v: Double)

// camera with known intrinsics and pose, opencv axes (x right, y down, z forward)
class PosedCamera(val intrinsics: Intrinsics, val cameraFromWorld: Rigid) {
    val centre: Vec3 by lazy { cameraFromWorld.inverse().t }

    // world point to camera coordinates
    fun toCamera(p: Vec3): Vec3 = cameraFromWorld.apply(p)

    // projects a world point to pixels, null if it is behind the camera
    fun project(p: Vec3): Pixel? {
        val c = toCamera(p)
        if (c.z <= 1e-9) return null
        return Pixel(
            intrinsics.fx * c.x / c.z + intrinsics.cx,
            intrinsics.fy * c.y / c.z + intrinsics.cy,
        )
    }
}

// pixel to normalised image coordinates
fun Intrinsics.normalise(p: Pixel) = Pixel((p.u - cx) / fx, (p.v - cy) / fy)

// average of the two focal lengths
fun Intrinsics.meanFocal() = (fx + fy) / 2.0
