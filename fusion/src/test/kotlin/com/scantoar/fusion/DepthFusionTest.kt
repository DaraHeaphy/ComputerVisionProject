package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.DepthFrame
import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DepthFusionTest {
    private val scene = SyntheticScene.build(SyntheticConfig(withDepth = true, depthNoiseMetres = 0.002))
    private val trueCameraFromWorld = scene.trueWorldFromCamera.map { it.inverse() }

    @BeforeTest
    fun loadOpenCv() = OpenCvTestSupport.load()

    @Test
    fun `fused points lie on the true surfaces`() {
        val fused = DepthFusion().fuse(scene.keyframes, trueCameraFromWorld, scene.volume).points
        assertTrue(fused.size > 1000, "only ${fused.size} points")
        val distances = SceneSurfaces.distancesToSurface(scene, fused).sorted()
        assertTrue(distances[distances.size / 2] < 0.004, "median ${distances[distances.size / 2]}")
        assertTrue(distances[(distances.size * 0.95).toInt()] < 0.01, "95th percentile ${distances[(distances.size * 0.95).toInt()]}")
    }

    @Test
    fun `low-confidence depth does not reach the model`() {
        // the fixture gives some pixels half their true depth at low confidence
        val strict = DepthFusion(DepthFusionConfig(minConfidence = 0.5f)).fuse(scene.keyframes, trueCameraFromWorld, scene.volume).points
        val accepting = DepthFusion(DepthFusionConfig(minConfidence = 0f, minKeyframesPerVoxel = 1))
            .fuse(scene.keyframes, trueCameraFromWorld, scene.volume).points
        val farFromSurface = { points: ColoredPoints -> SceneSurfaces.distancesToSurface(scene, points).count { it > 0.02 } }
        assertTrue(farFromSurface(strict) < farFromSurface(accepting))
    }

    @Test
    fun `surface triangles leave the gap between two depth layers open`() {
        val intrinsics = Intrinsics(30f, 30f, 1.5f, 0.5f, width = 4, height = 2)
        val depth = DepthFrame(
            shortArrayOf(400, 400, 600, 600, 400, 400, 600, 600),
            ByteArray(8) { 0xFF.toByte() },
            intrinsics,
        )
        val worldFromCamera = RigidTransform(Mat3.IDENTITY, Vec3(0.0, 0.05, -0.5))
        val keyframes = List(2) { index ->
            Keyframe(index, index.toLong(), ByteArray(8), ByteArray(24), intrinsics, worldFromCamera.toColumnMajor(), depth)
        }
        val volume = ScanVolume(RigidTransform.IDENTITY.toColumnMajor(), floatArrayOf(1f, 1f, 1f))
        val result = DepthFusion().fuse(keyframes, List(2) { worldFromCamera.inverse() }, volume)
        val triangleIndices = assertNotNull(result.triangleIndices)
        val drawnLayers = triangleIndices.asList().chunked(3).map { triangle ->
            val sides = triangle.map { vertexIndex -> result.points.positions[vertexIndex * 3 + 2] > 0f }.toSet()
            assertEquals(1, sides.size, "triangle crosses the depth gap")
            sides.single()
        }.toSet()
        assertEquals(setOf(false, true), drawnLayers)
    }

    @Test
    fun `keyframes without a pose or depth contribute nothing`() {
        val everyOtherPose = trueCameraFromWorld.mapIndexed { i, pose -> if (i % 2 == 0) pose else null }
        assertEquals(scene.keyframes.size / 2, DepthFusion().fuse(scene.keyframes, everyOtherPose, scene.volume).keyframesUsed)
        val withoutDepth = SyntheticScene.build()
        assertEquals(0, DepthFusion().fuse(withoutDepth.keyframes, trueCameraFromWorld, withoutDepth.volume).points.size)
    }

    @Test
    fun `voxel cap bounds memory`() {
        val capped = DepthFusion(DepthFusionConfig(maxVoxels = 500)).fuse(scene.keyframes, trueCameraFromWorld, scene.volume)
        assertEquals(500, capped.voxelsAllocated)
        assertTrue(capped.droppedObservations > 0)
    }

    @Test
    fun `a voxel averages by confidence and needs several keyframes`() {
        val grid = VoxelGrid(voxelSizeMetres = 0.01, maxVoxels = 10)
        val red = floatArrayOf(1f, 0f, 0f)
        grid.addObservation(Vec3(-0.001, 0.0, 0.0), red, weight = 1.0, keyframeIndex = 0)
        grid.addObservation(Vec3(-0.007, 0.0, 0.0), red, weight = 2.0, keyframeIndex = 1)
        grid.addObservation(Vec3(0.05, 0.0, 0.0), red, weight = 1.0, keyframeIndex = 0)
        grid.addObservation(Vec3(1e5, 0.0, 0.0), red, weight = 1.0, keyframeIndex = 1)
        grid.addObservation(Vec3(Double.NaN, 0.0, 0.0), red, weight = 1.0, keyframeIndex = 1)

        val seenTwice = grid.weightedCentroidsSeenBy(minKeyframes = 2)
        assertEquals(1, seenTwice.size)
        assertEquals(-0.005f, seenTwice.positions[0], 1e-6f)
        assertEquals(2, grid.weightedCentroidsSeenBy(minKeyframes = 1).size)
    }
}
