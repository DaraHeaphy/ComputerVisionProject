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

/** Tuning parameters for [DepthFusion]. */
data class DepthFusionConfig(
    /** Edge length of a voxel; one output point is produced per occupied voxel. */
    val voxelSizeMetres: Double = 0.01,
    /** Minimum ARCore depth confidence, in [0, 1], for a depth pixel to be used. */
    val minConfidence: Float = 0.5f,
    /** Minimum number of distinct keyframes that must see a voxel; a surface seen by one keyframe only is more likely a depth artefact. */
    val minKeyframesPerVoxel: Int = 2,
    /** Use every n-th depth pixel in each direction; 1 uses them all. */
    val pixelStride: Int = 1,
    /** Cap on allocated voxels, which bounds memory on a phone if the volume is large compared with the voxel size. */
    val maxVoxels: Int = 200_000,
)

/**
 * A sparse voxel hash that averages depth observations.
 * Each voxel keeps confidence-weighted sums of positions and colours, so its output point is a weighted centroid.
 */
class VoxelGrid(private val voxelSizeMetres: Double, private val maxVoxels: Int) {
    /** Running confidence-weighted sums for one voxel, and how many distinct keyframes saw it. [id] is its creation order. */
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

    /** How many observations were discarded because they would have needed a new voxel beyond the cap. */
    var observationsDroppedAtCap = 0L
        private set

    /** How many voxels are allocated. */
    val voxelCount get() = voxelsByKey.size

    /**
     * Adds one weighted, coloured 3D observation to the voxel containing [position].
     * Non-finite positions, non-positive weights and points too far away to pack into a key are ignored.
     * Keyframes must be added one after another for the per-voxel keyframe count to be correct.
     *
     * @return the id of the voxel that received the observation, or [MISSING_DEPTH_VOXEL] if it was ignored.
     */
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

    /** One point per voxel seen by at least [minKeyframes] keyframes, at its weighted mean position and colour. */
    fun weightedCentroidsSeenBy(minKeyframes: Int): ColoredPoints = exportSurfaceVertices(minKeyframes).points

    /**
     * Like [weightedCentroidsSeenBy], but also returns which output vertex each voxel id became,
     * so the mesh builder can turn voxel triangles into vertex indices.
     */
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

    /** Packs the voxel coordinates of [position] into one Long, 21 signed bits per axis; null for points too far away to pack. */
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

/**
 * Densifies the model by back-projecting ARCore raw depth from every posed keyframe into a voxel grid
 * cropped to the scan volume. Keyframes without depth or without a pose are skipped.
 */
class DepthFusion(private val config: DepthFusionConfig = DepthFusionConfig()) {

    /**
     * The fused points, statistics about the fusion run and, when a surface could be built,
     * the triangle indices of the depth mesh into [points].
     */
    class Result(
        val points: ColoredPoints,
        val voxelsAllocated: Int,
        val droppedObservations: Long,
        val keyframesUsed: Int,
        val triangleIndices: IntArray? = null,
    )

    /**
     * Fuses the depth of every keyframe that has both a depth frame and a pose.
     *
     * @param cameraFromWorld one pose per keyframe, in the same metric AR world as [volume]; null entries are skipped.
     * @param onProgress receives the fraction of keyframes processed, from 0 to 1.
     * @return points in the scan volume's object frame, plus a triangle mesh built from neighbouring depth pixels.
     * @throws CancellationException when the worker thread is interrupted between keyframes.
     */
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

    /**
     * Back-projects every confident depth pixel of one keyframe, keeps those inside the volume, colours them and adds them to [grid].
     *
     * @return the voxel id each depth pixel landed in, or [MISSING_DEPTH_VOXEL] for pixels that were skipped.
     */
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

    /** Lifts depth pixel (u, v) at [depthMetres] into a 3D point in the camera frame with the inverse pinhole model. */
    private fun backProject(depth: DepthFrame, u: Int, v: Int, depthMetres: Double): Vec3 {
        val k = depth.intrinsics
        return Vec3((u - k.cx) * depthMetres / k.fx, (v - k.cy) * depthMetres / k.fy, depthMetres)
    }

    /** Projects a camera-frame point into the colour image. Depth and colour share a camera centre but not a resolution, so the colour intrinsics are used. */
    private fun colourPixelOf(keyframe: Keyframe, cameraPoint: Vec3): Pixel {
        val k = keyframe.intrinsics
        return Pixel(k.fx * cameraPoint.x / cameraPoint.z + k.cx, k.fy * cameraPoint.y / cameraPoint.z + k.cy)
    }

    /** Checks that the depth and confidence arrays have one entry per pixel of the depth intrinsics. */
    private fun requireDepthMatchesIntrinsics(keyframe: Keyframe, depth: DepthFrame) {
        val pixelCount = depth.intrinsics.width * depth.intrinsics.height
        require(depth.depthMm.size == pixelCount && depth.confidence.size == pixelCount) {
            "Keyframe ${keyframe.id} depth size does not match its intrinsics"
        }
    }
}
