package com.scantoar.fusion

import com.scantoar.sfm.backend.Pixel
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import kotlin.math.floor
import kotlin.math.roundToInt

// settings for depth densification
data class DepthFusionConfig(
    // voxel edge length, 1 cm in the plan
    val voxelSizeMetres: Double = 0.01,
    // depth pixels below this confidence (0..1) are ignored
    val minConfidence: Float = 0.5f,
    // a voxel is output only if this many keyframes saw it
    val minKeyframesPerVoxel: Int = 2,
    // use every n-th depth pixel in each direction
    val pixelStride: Int = 1,
    // hard cap on allocated voxels
    val maxVoxels: Int = 200_000,
)

// sparse voxel hash of confidence-weighted positions and colours
class VoxelGrid(private val voxelSize: Double, private val maxVoxels: Int) {
    // running weighted sums for one voxel
    private class Voxel {
        var x = 0.0
        var y = 0.0
        var z = 0.0
        var r = 0.0
        var g = 0.0
        var b = 0.0
        var weight = 0.0
        var keyframes = 0
        var lastKeyframe = -1
    }

    private val voxels = HashMap<Long, Voxel>()

    // observations not stored because the voxel cap was reached
    var dropped = 0L
        private set

    val size get() = voxels.size

    // adds one weighted, coloured observation from a keyframe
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
        voxel.x += p.x * weight
        voxel.y += p.y * weight
        voxel.z += p.z * weight
        voxel.r += rgb[0] * weight
        voxel.g += rgb[1] * weight
        voxel.b += rgb[2] * weight
        voxel.weight += weight
        // keyframes arrive one after another, so this counts distinct keyframes
        if (voxel.lastKeyframe != keyframe) {
            voxel.keyframes++
            voxel.lastKeyframe = keyframe
        }
    }

    // weighted centroids and colours of voxels seen by enough keyframes
    fun extract(minKeyframes: Int): ColoredPoints {
        val kept = voxels.values.filter { it.keyframes >= minKeyframes }
        val pos = FloatArray(kept.size * 3)
        val col = FloatArray(kept.size * 3)
        for ((i, v) in kept.withIndex()) {
            pos[3 * i] = (v.x / v.weight).toFloat()
            pos[3 * i + 1] = (v.y / v.weight).toFloat()
            pos[3 * i + 2] = (v.z / v.weight).toFloat()
            col[3 * i] = (v.r / v.weight).toFloat()
            col[3 * i + 1] = (v.g / v.weight).toFloat()
            col[3 * i + 2] = (v.b / v.weight).toFloat()
        }
        return ColoredPoints(pos, col)
    }

    // packs floor(p / size) into 21 signed bits per axis, null if out of range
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

// densifies the model with arcore raw depth (plan section 7, step 7)
class DepthFusion(private val config: DepthFusionConfig = DepthFusionConfig()) {

    // fused points plus counts for diagnostics
    class Result(val points: ColoredPoints, val voxelsAllocated: Int, val droppedObservations: Long, val keyframesUsed: Int)

    // back-projects, crops, colours and fuses depth; keyframes without depth or pose are skipped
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
                    // x = (u - cx) z / fx, y = (v - cy) z / fy with the depth intrinsics
                    val z = mm / 1000.0
                    val cam = Vec3((u - di.cx) * z / di.fx, (v - di.cy) * z / di.fy, z)
                    val local = objectFromCamera.apply(cam)
                    if (!crop.contains(local)) continue
                    // depth and colour share the camera centre, so project with the colour intrinsics
                    val rgbPixel = Pixel(k3.fx * cam.x / z + k3.cx, k3.fy * cam.y / z + k3.cy)
                    grid.add(local, ModelAssembler.sampleColor(kf, rgbPixel), conf / 255.0, k)
                }
            }
        }
        onProgress(1f)
        return Result(grid.extract(config.minKeyframesPerVoxel), grid.size, grid.dropped, used)
    }
}
