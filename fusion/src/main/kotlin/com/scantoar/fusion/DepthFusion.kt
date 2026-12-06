package com.scantoar.fusion

import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import kotlin.math.floor
import kotlin.math.roundToInt

data class DepthFusionConfig(
    /** Voxel edge length; the plan starts at 1 cm. */
    val voxelSizeMetres: Double = 0.01,
    /** Depth pixels below this confidence (0..1) are ignored. */
    val minConfidence: Float = 0.5f,
    /** A voxel is output only if this many distinct keyframes observed it. */
    val minKeyframesPerVoxel: Int = 2,
    /** Process every n-th depth pixel in each direction. */
    val pixelStride: Int = 1,
    /** Hard cap on allocated voxels; observations that would create more are dropped. */
    val maxVoxels: Int = 200_000,
)

/** Sparse voxel hash accumulating confidence-weighted positions and colours. */
class VoxelGrid(private val voxelSize: Double, private val maxVoxels: Int) {
    private class Voxel {
        var x = 0.0; var y = 0.0; var z = 0.0
        var r = 0.0; var g = 0.0; var b = 0.0
        var weight = 0.0
        var keyframes = 0
        var lastKeyframe = -1
    }

    private val voxels = HashMap<Long, Voxel>()

    /** Observations not stored because the voxel cap was reached. */
    var dropped = 0L
        private set

    val size get() = voxels.size

    fun add(p: Vec3, rgb: FloatArray, weight: Double, keyframe: Int) {
        if (!p.isFinite() || !(weight > 0.0) || !weight.isFinite()) return
        val key = key(p) ?: return
        val voxel = voxels[key] ?: run {
            if (voxels.size >= maxVoxels) {
                dropped++
                return
            }
            Voxel().also { voxels[key] = it }
        }
        voxel.x += p.x * weight; voxel.y += p.y * weight; voxel.z += p.z * weight
        voxel.r += rgb[0] * weight; voxel.g += rgb[1] * weight; voxel.b += rgb[2] * weight
        voxel.weight += weight
        if (voxel.lastKeyframe != keyframe) {
            // Keyframes are integrated one after another, so this counts distinct keyframes.
            voxel.keyframes++
            voxel.lastKeyframe = keyframe
        }
    }

    /** Weighted centroids and colours of voxels seen by at least [minKeyframes] keyframes. */
    fun extract(minKeyframes: Int): ColoredPoints {
        val kept = voxels.values.filter { it.keyframes >= minKeyframes }
        val pos = FloatArray(kept.size * 3)
        val col = FloatArray(kept.size * 3)
        for ((i, v) in kept.withIndex()) {
            pos[3 * i] = (v.x / v.weight).toFloat(); pos[3 * i + 1] = (v.y / v.weight).toFloat(); pos[3 * i + 2] = (v.z / v.weight).toFloat()
            col[3 * i] = (v.r / v.weight).toFloat(); col[3 * i + 1] = (v.g / v.weight).toFloat(); col[3 * i + 2] = (v.b / v.weight).toFloat()
        }
        return ColoredPoints(pos, col)
    }

    /** Packs `floor(p / s)` per axis into 21 signed bits each; null outside that range. */
    fun key(p: Vec3): Long? {
        val ix = floor(p.x / voxelSize).toLong()
        val iy = floor(p.y / voxelSize).toLong()
        val iz = floor(p.z / voxelSize).toLong()
        if (ix !in RANGE || iy !in RANGE || iz !in RANGE) return null
        return ((ix + OFFSET) shl 42) or ((iy + OFFSET) shl 21) or (iz + OFFSET)
    }

    private companion object {
        const val OFFSET = 1L shl 20
        val RANGE = -OFFSET until OFFSET
    }
}

/**
 * Densifies the model with ARCore raw depth (plan section 7, step 7).
 * Each depth pixel is back-projected with `X = (u − cx)Z / fx`, `Y = (v − cy)Z / fy` using the
 * depth intrinsics, moved into the world with the keyframe's chosen pose, cropped to the scan
 * volume, coloured from the RGB image and fused in the object frame.
 */
class DepthFusion(private val config: DepthFusionConfig = DepthFusionConfig()) {

    class Result(val points: ColoredPoints, val voxelsAllocated: Int, val droppedObservations: Long, val keyframesUsed: Int)

    /** [cameraFromWorld] gives the pose per keyframe (null when unregistered, which is skipped). */
    fun fuse(
        keyframes: List<Keyframe>,
        cameraFromWorld: List<Rigid?>,
        volume: ScanVolume,
        onProgress: (Float) -> Unit = {},
    ): Result {
        require(cameraFromWorld.size == keyframes.size)
        require(config.pixelStride >= 1)
        val crop = VolumeCrop(volume)
        val grid = VoxelGrid(config.voxelSizeMetres, config.maxVoxels)
        val minConf = (config.minConfidence * 255f).roundToInt()
        var used = 0
        for ((k, kf) in keyframes.withIndex()) {
            onProgress(k.toFloat() / keyframes.size)
            val depth = kf.depth ?: continue
            val pose = cameraFromWorld[k] ?: continue
            val di = depth.intrinsics
            require(depth.depthMm.size == di.width * di.height && depth.confidence.size == depth.depthMm.size) {
                "Keyframe ${kf.id} depth size does not match its intrinsics"
            }
            val objectFromCamera = crop.objectFromWorld.compose(pose.inverse())
            val k3 = kf.intrinsics
            used++
            for (v in 0 until di.height step config.pixelStride) {
                for (u in 0 until di.width step config.pixelStride) {
                    val i = v * di.width + u
                    val mm = depth.depthMm[i].toInt() and 0xFFFF
                    if (mm == 0) continue
                    val conf = depth.confidence[i].toInt() and 0xFF
                    if (conf < minConf) continue
                    val z = mm / 1000.0
                    val cam = Vec3((u - di.cx) * z / di.fx, (v - di.cy) * z / di.fy, z)
                    val local = objectFromCamera.apply(cam)
                    if (!crop.contains(local)) continue
                    // Depth and colour share the camera centre; project with the colour intrinsics.
                    val rgb = ModelAssembler.sampleColor(
                        kf,
                        com.scantoar.sfm.backend.Pixel(k3.fx * cam.x / z + k3.cx, k3.fy * cam.y / z + k3.cy),
                    )
                    grid.add(local, rgb, conf / 255.0, k)
                }
            }
        }
        onProgress(1f)
        return Result(grid.extract(config.minKeyframesPerVoxel), grid.size, grid.dropped, used)
    }
}
