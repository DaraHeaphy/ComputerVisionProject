package com.scantoar.fusion

import com.scantoar.sfm.backend.Pixel
import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.DepthFrame
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import java.util.concurrent.CancellationException
import kotlin.math.floor
import kotlin.math.roundToInt

data class DepthFusionConfig(
    val voxelSizeMetres: Double = 0.01,
    // confidence in [0, 1]
    val minConfidence: Float = 0.5f,
    // a surface seen by one keyframe only is more likely a depth artefact
    val minKeyframesPerVoxel: Int = 2,
    val pixelStride: Int = 1,
    // bounds memory on a phone if the volume is large compared with the voxel size
    val maxVoxels: Int = 200_000,
)

// sparse voxel hash; each voxel keeps confidence-weighted sums of positions and colours
class VoxelGrid(private val voxelSizeMetres: Double, private val maxVoxels: Int) {
    private class Voxel(val id: Int) {
        var weightedX = 0.0
        var weightedY = 0.0
        var weightedZ = 0.0
        var weightedR = 0.0
        var weightedG = 0.0
        var weightedB = 0.0
        var totalWeight = 0.0
        var keyframeCount = 0
        var lastKeyframe = -1
    }

    private val voxelsByKey = HashMap<Long, Voxel>()

    var observationsDroppedAtCap = 0L
        private set

    val voxelCount get() = voxelsByKey.size

    internal fun addObservation(position: Vec3, rgb: FloatArray, weight: Double, keyframeIndex: Int): Int {
        if (!position.isFinite() || !(weight > 0.0) || !weight.isFinite()) return MISSING_DEPTH_VOXEL
        val key = keyFor(position) ?: return MISSING_DEPTH_VOXEL
        val voxel = voxelsByKey[key] ?: run {
            if (voxelsByKey.size >= maxVoxels) {
                observationsDroppedAtCap++
                return MISSING_DEPTH_VOXEL
            }
            Voxel(voxelsByKey.size).also { voxelsByKey[key] = it }
        }
        voxel.weightedX += position.x * weight
        voxel.weightedY += position.y * weight
        voxel.weightedZ += position.z * weight
        voxel.weightedR += rgb[0] * weight
        voxel.weightedG += rgb[1] * weight
        voxel.weightedB += rgb[2] * weight
        voxel.totalWeight += weight
        // keyframes are fused one after another, so this counts distinct keyframes
        if (voxel.lastKeyframe != keyframeIndex) {
            voxel.keyframeCount++
            voxel.lastKeyframe = keyframeIndex
        }
        return voxel.id
    }

    fun weightedCentroidsSeenBy(minKeyframes: Int): ColoredPoints = exportSurfaceVertices(minKeyframes).points

    internal fun exportSurfaceVertices(minKeyframes: Int): FusedSurfaceVertices {
        val points = ColoredPointsBuilder()
        val vertexIndexByVoxelId = IntArray(voxelCount) { MISSING_DEPTH_VOXEL }
        var vertexCount = 0
        for (voxel in voxelsByKey.values) {
            if (voxel.keyframeCount < minKeyframes) continue
            vertexIndexByVoxelId[voxel.id] = vertexCount++
            val w = voxel.totalWeight
            points.add(
                Vec3(voxel.weightedX / w, voxel.weightedY / w, voxel.weightedZ / w),
                floatArrayOf((voxel.weightedR / w).toFloat(), (voxel.weightedG / w).toFloat(), (voxel.weightedB / w).toFloat()),
            )
        }
        return FusedSurfaceVertices(points.build(), vertexIndexByVoxelId)
    }

    // 21 signed bits per axis; null for points too far away to pack
    private fun keyFor(position: Vec3): Long? {
        val ix = floor(position.x / voxelSizeMetres).toLong()
        val iy = floor(position.y / voxelSizeMetres).toLong()
        val iz = floor(position.z / voxelSizeMetres).toLong()
        if (ix !in PACKABLE_RANGE || iy !in PACKABLE_RANGE || iz !in PACKABLE_RANGE) return null
        return ((ix + OFFSET) shl 42) or ((iy + OFFSET) shl 21) or (iz + OFFSET)
    }

    private companion object {
        const val OFFSET = 1L shl 20
        val PACKABLE_RANGE = -OFFSET until OFFSET
    }
}

// densifies the sparse model with arcore raw depth; keyframes without depth or pose are skipped
class DepthFusion(private val config: DepthFusionConfig = DepthFusionConfig()) {

    class Result(
        val points: ColoredPoints,
        val voxelsAllocated: Int,
        val droppedObservations: Long,
        val keyframesUsed: Int,
        val triangleIndices: IntArray? = null,
    )

    fun fuse(
        keyframes: List<Keyframe>,
        cameraFromWorld: List<RigidTransform?>,
        volume: ScanVolume,
        onProgress: (Float) -> Unit = {},
    ): Result {
        require(cameraFromWorld.size == keyframes.size)
        require(config.pixelStride >= 1)
        val crop = VolumeCrop(volume)
        val grid = VoxelGrid(config.voxelSizeMetres, config.maxVoxels)
        val surfaceMesh = DepthSurfaceMeshBuilder(config.voxelSizeMetres)
        var keyframesUsed = 0
        for ((k, keyframe) in keyframes.withIndex()) {
            if (Thread.currentThread().isInterrupted) throw CancellationException("Depth fusion cancelled")
            onProgress(k.toFloat() / keyframes.size)
            val depth = keyframe.depth ?: continue
            val pose = cameraFromWorld[k] ?: continue
            requireDepthMatchesIntrinsics(keyframe, depth)
            val voxelIdsByDepthPixel =
                addKeyframeDepth(grid, crop, k, keyframe, depth, crop.objectFromWorld.afterApplying(pose.inverse()))
            surfaceMesh.observeDepthImage(depth, voxelIdsByDepthPixel, config.pixelStride, k)
            keyframesUsed++
        }
        val surfaceVertices = grid.exportSurfaceVertices(config.minKeyframesPerVoxel)
        val triangleIndices = surfaceMesh.buildTriangleIndices(surfaceVertices)
        onProgress(1f)
        return Result(surfaceVertices.points, grid.voxelCount, grid.observationsDroppedAtCap, keyframesUsed, triangleIndices)
    }

    private fun addKeyframeDepth(
        grid: VoxelGrid,
        crop: VolumeCrop,
        keyframeIndex: Int,
        keyframe: Keyframe,
        depth: DepthFrame,
        objectFromCamera: RigidTransform,
    ): IntArray {
        val minConfidence255 = (config.minConfidence * 255f).roundToInt()
        val width = depth.intrinsics.width
        val voxelIdsByDepthPixel = IntArray(depth.depthMm.size) { MISSING_DEPTH_VOXEL }
        for (v in 0 until depth.intrinsics.height step config.pixelStride) {
            for (u in 0 until width step config.pixelStride) {
                val index = v * width + u
                val depthMm = depth.depthMm[index].toInt() and 0xFFFF
                val confidence255 = depth.confidence[index].toInt() and 0xFF
                // arcore reports 0 mm where it has no depth estimate
                if (depthMm == 0 || confidence255 < minConfidence255) continue
                val cameraPoint = backProject(depth, u, v, depthMm / 1000.0)
                val objectPoint = objectFromCamera.transform(cameraPoint)
                if (!crop.containsObjectFramePoint(objectPoint)) continue
                val colour = ModelAssembler.nearestPixelColour(keyframe, colourPixelOf(keyframe, cameraPoint))
                voxelIdsByDepthPixel[index] = grid.addObservation(objectPoint, colour, confidence255 / 255.0, keyframeIndex)
            }
        }
        return voxelIdsByDepthPixel
    }

    private fun backProject(depth: DepthFrame, u: Int, v: Int, depthMetres: Double): Vec3 {
        val k = depth.intrinsics
        return Vec3((u - k.cx) * depthMetres / k.fx, (v - k.cy) * depthMetres / k.fy, depthMetres)
    }

    // depth and colour images share a camera centre but not a resolution, so reproject with the colour intrinsics
    private fun colourPixelOf(keyframe: Keyframe, cameraPoint: Vec3): Pixel {
        val k = keyframe.intrinsics
        return Pixel(k.fx * cameraPoint.x / cameraPoint.z + k.cx, k.fy * cameraPoint.y / cameraPoint.z + k.cy)
    }

    private fun requireDepthMatchesIntrinsics(keyframe: Keyframe, depth: DepthFrame) {
        val pixelCount = depth.intrinsics.width * depth.intrinsics.height
        require(depth.depthMm.size == pixelCount && depth.confidence.size == pixelCount) {
            "Keyframe ${keyframe.id} depth size does not match its intrinsics"
        }
    }
}
