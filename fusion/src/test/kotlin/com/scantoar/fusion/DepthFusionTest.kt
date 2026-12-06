package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.math.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DepthFusionTest {
    @BeforeTest
    fun load() = OpenCvTestSupport.load()

    private val scene = SyntheticScene.build(SyntheticConfig(withDepth = true, depthNoiseMetres = 0.002))
    private val truePoses = scene.trueWorldFromCamera.map { it.inverse() }

    /** Distance from an object-frame point to the surface of the box or the table. */
    private fun surfaceDistance(p: Vec3): Double {
        val half = scene.config.boxSize / 2
        val h = scene.config.boxSize
        val dx = abs(p.x) - half
        val dz = abs(p.z) - half
        val outside = Vec3(max(dx, 0.0), max(max(p.y - h, -p.y), 0.0), max(dz, 0.0)).norm()
        val inside = minOf(-dx, -dz, h - p.y, p.y)
        val toBox = if (outside > 0) outside else inside
        return minOf(toBox, abs(p.y))
    }

    @Test
    fun `fused voxels lie on the true surfaces`() {
        val r = DepthFusion().fuse(scene.keyframes, truePoses, scene.volume)
        assertTrue(r.points.size > 1000, "only ${r.points.size} voxels")
        val d = (0 until r.points.size).map {
            surfaceDistance(Vec3(r.points.positions[3 * it].toDouble(), r.points.positions[3 * it + 1].toDouble(), r.points.positions[3 * it + 2].toDouble()))
        }.sorted()
        assertTrue(d[d.size / 2] < 0.004, "median surface distance ${d[d.size / 2]}")
        assertTrue(d[(d.size * 0.95).toInt()] < 0.01, "95th percentile ${d[(d.size * 0.95).toInt()]}")
    }

    @Test
    fun `low-confidence depth is rejected`() {
        // The fixture gives 5% of pixels wrong depth at confidence 40/255.
        val strict = DepthFusion(DepthFusionConfig(minConfidence = 0.5f)).fuse(scene.keyframes, truePoses, scene.volume)
        val lax = DepthFusion(DepthFusionConfig(minConfidence = 0f)).fuse(scene.keyframes, truePoses, scene.volume)
        assertTrue(lax.voxelsAllocated > strict.voxelsAllocated)
    }

    @Test
    fun `unregistered keyframes and keyframes without depth are skipped`() {
        val poses = truePoses.mapIndexed { i, p -> if (i % 2 == 0) p else null }
        assertEquals(scene.keyframes.size / 2, DepthFusion().fuse(scene.keyframes, poses, scene.volume).keyframesUsed)
        val noDepth = SyntheticScene.build()
        assertEquals(0, DepthFusion().fuse(noDepth.keyframes, truePoses, noDepth.volume).points.size)
    }

    @Test
    fun `voxel cap bounds memory`() {
        val r = DepthFusion(DepthFusionConfig(maxVoxels = 500)).fuse(scene.keyframes, truePoses, scene.volume)
        assertEquals(500, r.voxelsAllocated)
        assertTrue(r.droppedObservations > 0)
    }

    @Test
    fun `voxel keys handle negative coordinates`() {
        val grid = VoxelGrid(0.01, 10)
        assertNotEquals(grid.key(Vec3(-0.001, 0.0, 0.0)), grid.key(Vec3(0.001, 0.0, 0.0)))
        assertEquals(grid.key(Vec3(-0.001, 0.0, 0.0)), grid.key(Vec3(-0.009, 0.0, 0.0)))
        assertNull(grid.key(Vec3(1e5, 0.0, 0.0)))
    }

    @Test
    fun `voxels report weighted centroids and need several keyframes`() {
        val grid = VoxelGrid(0.01, 10)
        val red = floatArrayOf(1f, 0f, 0f)
        grid.add(Vec3(0.001, 0.0, 0.0), red, 1.0, keyframe = 0)
        grid.add(Vec3(0.004, 0.0, 0.0), red, 2.0, keyframe = 1)
        grid.add(Vec3(0.050, 0.0, 0.0), red, 1.0, keyframe = 0)
        val out = grid.extract(minKeyframes = 2)
        assertEquals(1, out.size)
        assertEquals(0.003f, out.positions[0], 1e-6f)
        assertEquals(2, grid.extract(minKeyframes = 1).size)
    }

    @Test
    fun `invalid weights and coordinates are ignored`() {
        val grid = VoxelGrid(0.01, 10)
        grid.add(Vec3(Double.NaN, 0.0, 0.0), floatArrayOf(0f, 0f, 0f), 1.0, 0)
        grid.add(Vec3(0.0, 0.0, 0.0), floatArrayOf(0f, 0f, 0f), 0.0, 0)
        grid.add(Vec3(0.0, 0.0, 0.0), floatArrayOf(0f, 0f, 0f), Double.NaN, 0)
        assertEquals(0, grid.size)
    }
}
