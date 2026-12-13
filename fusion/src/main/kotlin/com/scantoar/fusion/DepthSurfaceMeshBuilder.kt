package com.scantoar.fusion

import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.DepthFrame
import kotlin.math.abs

/** Marks a depth pixel that did not land in any voxel (no depth, low confidence, outside the volume or past the voxel cap). */
internal const val MISSING_DEPTH_VOXEL = -1

/**
 * The fused point cloud and, for each voxel id, the index of its vertex in [points],
 * or [MISSING_DEPTH_VOXEL] if the voxel was seen by too few keyframes to become a vertex.
 */
internal class FusedSurfaceVertices(val points: ColoredPoints, val vertexIndexByVoxelId: IntArray)

/**
 * Builds a triangle mesh over the fused depth points using each depth image's pixel grid as connectivity.
 *
 * Every 2x2 block of neighbouring depth pixels proposes two triangles between the voxels those pixels fell into.
 * Triangles that span a large depth jump (likely an occlusion edge) or a long edge are rejected, and candidates
 * seen from more keyframes win when views disagree. Edge lengths are limited to three voxels.
 */
internal class DepthSurfaceMeshBuilder(voxelSizeMetres: Double) {
    private val maximumEdgeMetres = 3 * voxelSizeMetres
    private val maximumDepthJumpMillimetres = maximumEdgeMetres * 1000
    private val candidatesByVoxelTriple = LinkedHashMap<VoxelTriple, ObservedTriangle>()

    /**
     * Proposes triangles from one keyframe's depth image.
     *
     * Each pixel quad is split along the diagonal that does not touch a missing pixel, or else the one with the smaller depth jump.
     *
     * @param voxelIdsByPixel the voxel each depth pixel was fused into, from the depth fusion pass.
     * @param stride the pixel stride used during fusion, so only fused pixels are connected.
     */
    fun observeDepthImage(depth: DepthFrame, voxelIdsByPixel: IntArray, stride: Int, keyframeIndex: Int) {
        val width = depth.intrinsics.width
        val rowStep = width * stride
        for (row in 0 until depth.intrinsics.height - stride step stride) {
            for (column in 0 until width - stride step stride) {
                val topLeft = row * width + column
                val topRight = topLeft + stride
                val bottomLeft = topLeft + rowStep
                val bottomRight = bottomLeft + stride
                val useTopRightToBottomLeftDiagonal = when {
                    voxelIdsByPixel[topLeft] == MISSING_DEPTH_VOXEL ||
                        voxelIdsByPixel[bottomRight] == MISSING_DEPTH_VOXEL -> true
                    voxelIdsByPixel[topRight] == MISSING_DEPTH_VOXEL ||
                        voxelIdsByPixel[bottomLeft] == MISSING_DEPTH_VOXEL -> false
                    voxelIdsByPixel[topLeft] == voxelIdsByPixel[bottomRight] -> true
                    voxelIdsByPixel[topRight] == voxelIdsByPixel[bottomLeft] -> false
                    else -> depthJumpMillimetres(depth, topRight, bottomLeft) <=
                        depthJumpMillimetres(depth, topLeft, bottomRight)
                }

                if (useTopRightToBottomLeftDiagonal) {
                    observeTriangle(depth, voxelIdsByPixel, topLeft, bottomLeft, topRight, keyframeIndex)
                    observeTriangle(depth, voxelIdsByPixel, topRight, bottomLeft, bottomRight, keyframeIndex)
                } else {
                    observeTriangle(depth, voxelIdsByPixel, topLeft, bottomLeft, bottomRight, keyframeIndex)
                    observeTriangle(depth, voxelIdsByPixel, topLeft, bottomRight, topRight, keyframeIndex)
                }
            }
        }
    }

    /**
     * Records a candidate triangle between the voxels of three pixels, or counts another keyframe for an existing one.
     * Triangles with a missing or repeated voxel, or a depth jump above the edge limit, are skipped.
     */
    private fun observeTriangle(
        depth: DepthFrame,
        voxelIdsByPixel: IntArray,
        pixelA: Int,
        pixelB: Int,
        pixelC: Int,
        keyframeIndex: Int,
    ) {
        val voxelA = voxelIdsByPixel[pixelA]
        val voxelB = voxelIdsByPixel[pixelB]
        val voxelC = voxelIdsByPixel[pixelC]
        if (minOf(voxelA, voxelB, voxelC) < 0 || voxelA == voxelB || voxelB == voxelC || voxelC == voxelA) return
        if (
            depthJumpMillimetres(depth, pixelA, pixelB) > maximumDepthJumpMillimetres ||
            depthJumpMillimetres(depth, pixelB, pixelC) > maximumDepthJumpMillimetres ||
            depthJumpMillimetres(depth, pixelC, pixelA) > maximumDepthJumpMillimetres
        ) return

        val first = minOf(voxelA, voxelB, voxelC)
        val last = maxOf(voxelA, voxelB, voxelC)
        val key = VoxelTriple(first, voxelA + voxelB + voxelC - first - last, last)
        val existingTriangle = candidatesByVoxelTriple[key]
        if (existingTriangle != null) {
            existingTriangle.recordKeyframe(keyframeIndex)
        } else if (candidatesByVoxelTriple.size < MAXIMUM_TRIANGLE_CANDIDATES) {
            candidatesByVoxelTriple[key] = ObservedTriangle(voxelA, voxelB, voxelC, keyframeIndex)
        }
    }

    /**
     * Turns the candidate triangles into vertex indices into [FusedSurfaceVertices.points].
     *
     * Candidates are taken most-observed first; a triangle is dropped if a vertex was filtered out, if it reuses a
     * directed edge (which would make the mesh non-manifold), or if it is too long or degenerate.
     *
     * @return three indices per triangle, or null if no triangle survived.
     */
    fun buildTriangleIndices(surface: FusedSurfaceVertices): IntArray? {
        val outputIndices = IntArray(candidatesByVoxelTriple.size * 3)
        val usedDirectedEdges = HashSet<Long>()
        var indexCount = 0
        // Prefer faces seen in more views when neighbouring views proposed conflicting triangulations.
        for (candidate in candidatesByVoxelTriple.values.sortedByDescending { it.keyframeCount }) {
            val vertexA = surface.vertexIndexByVoxelId[candidate.voxelA]
            val vertexB = surface.vertexIndexByVoxelId[candidate.voxelB]
            val vertexC = surface.vertexIndexByVoxelId[candidate.voxelC]
            if (minOf(vertexA, vertexB, vertexC) < 0) continue

            val edgeAB = directedEdgeKey(vertexA, vertexB)
            val edgeBC = directedEdgeKey(vertexB, vertexC)
            val edgeCA = directedEdgeKey(vertexC, vertexA)
            if (edgeAB in usedDirectedEdges || edgeBC in usedDirectedEdges || edgeCA in usedDirectedEdges) continue
            if (!formsLocalSurfaceTriangle(surface.points.positions, vertexA, vertexB, vertexC)) continue

            usedDirectedEdges.add(edgeAB)
            usedDirectedEdges.add(edgeBC)
            usedDirectedEdges.add(edgeCA)
            outputIndices[indexCount++] = vertexA
            outputIndices[indexCount++] = vertexB
            outputIndices[indexCount++] = vertexC
        }
        return if (indexCount > 0) outputIndices.copyOf(indexCount) else null
    }

    /** True if every edge is within the edge limit and the triangle has non-zero area. */
    private fun formsLocalSurfaceTriangle(positions: FloatArray, vertexA: Int, vertexB: Int, vertexC: Int): Boolean {
        val pointA = vertexPosition(positions, vertexA)
        val pointB = vertexPosition(positions, vertexB)
        val pointC = vertexPosition(positions, vertexC)
        val edgeAB = pointB - pointA
        val edgeAC = pointC - pointA
        val edgeBC = pointC - pointB
        val maximumEdgeSquared = maximumEdgeMetres * maximumEdgeMetres
        if (
            (edgeAB dot edgeAB) > maximumEdgeSquared ||
            (edgeAC dot edgeAC) > maximumEdgeSquared ||
            (edgeBC dot edgeBC) > maximumEdgeSquared
        ) return false
        val faceNormal = edgeAB cross edgeAC
        return (faceNormal dot faceNormal) > MINIMUM_DOUBLE_AREA_SQUARED
    }

    /** Reads vertex [vertexIndex] from a flat XYZ array. */
    private fun vertexPosition(positions: FloatArray, vertexIndex: Int): Vec3 {
        val offset = vertexIndex * 3
        return Vec3(positions[offset].toDouble(), positions[offset + 1].toDouble(), positions[offset + 2].toDouble())
    }

    /** The absolute depth difference between two depth pixels, in millimetres. */
    private fun depthJumpMillimetres(depth: DepthFrame, pixelA: Int, pixelB: Int): Int =
        abs((depth.depthMm[pixelA].toInt() and 0xFFFF) - (depth.depthMm[pixelB].toInt() and 0xFFFF))

    /** Packs a directed edge between two vertex indices into one Long. */
    private fun directedEdgeKey(start: Int, end: Int): Long = (start.toLong() shl 32) or end.toLong()

    /** Three voxel ids in ascending order, so the same triangle from any view gets the same key. */
    private data class VoxelTriple(val first: Int, val second: Int, val third: Int)

    /** A candidate triangle and the number of distinct keyframes that proposed it. */
    private class ObservedTriangle(val voxelA: Int, val voxelB: Int, val voxelC: Int, firstKeyframeIndex: Int) {
        private var lastKeyframeIndex = firstKeyframeIndex
        var keyframeCount = 1
            private set

        /** Counts [keyframeIndex] as another keyframe that sees this triangle, once per keyframe. */
        fun recordKeyframe(keyframeIndex: Int) {
            if (lastKeyframeIndex == keyframeIndex) return
            lastKeyframeIndex = keyframeIndex
            keyframeCount++
        }
    }

    private companion object {
        const val MAXIMUM_TRIANGLE_CANDIDATES = 100_000
        const val MINIMUM_DOUBLE_AREA_SQUARED = 1e-12
    }
}
