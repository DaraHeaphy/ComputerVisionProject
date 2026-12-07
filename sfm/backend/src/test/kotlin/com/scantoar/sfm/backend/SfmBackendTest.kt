package com.scantoar.sfm.backend

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionException
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SfmBackendTest {
    @BeforeTest
    fun load() = OpenCvTestSupport.load()

    private fun pointErrors(scene: SyntheticScene, r: SparseReconstruction) =
        r.points.map { (it.position - scene.worldPoints[it.trackId]).norm() }.sorted()

    @Test
    fun `noise-free scan is reconstructed at metric scale in the AR world`() {
        val scene = SyntheticScene.build()
        val r = SfmBackend().reconstruct(scene.keyframes, scene.pairs)
        assertEquals(PoseSource.SFM, r.poseSource)
        assertEquals(scene.keyframes.size, r.registeredKeyframes)
        assertTrue(r.alignmentRmseMetres!! < 1e-4)
        assertTrue(pointErrors(scene, r).last() < 1e-3, "max point error ${pointErrors(scene, r).last()} m")
        for ((k, pose) in r.cameraFromWorld.withIndex()) {
            assertTrue((pose!!.inverse().t - scene.trueWorldFromCamera[k].t).norm() < 1e-3)
        }
        assertNull(r.fallbackReason)
    }

    @Test
    fun `noisy scan with noisy ARCore poses stays within the plan targets`() {
        val scene = SyntheticScene.build(
            SyntheticConfig(pixelNoise = 0.5, outlierFraction = 0.02, arPoseNoiseMetres = 0.005),
        )
        val r = SfmBackend().reconstruct(scene.keyframes, scene.pairs)
        assertEquals(PoseSource.SFM, r.poseSource)
        assertTrue(r.registeredKeyframes >= 0.8 * scene.keyframes.size)
        assertTrue(r.alignmentRmseMetres!! < 0.03)
        assertTrue(r.meanReprojectionErrorPx < 2.0)
        val errors = pointErrors(scene, r)
        assertTrue(errors[errors.size / 2] < 0.01, "median point error ${errors[errors.size / 2]} m")
    }

    @Test
    fun `alternating refinement reduces trajectory error`() {
        val scene = SyntheticScene.build(SyntheticConfig(pixelNoise = 1.0, outlierFraction = 0.02))
        val without = SfmBackend(SfmConfig(refinementRounds = 0, maxAlignmentRmseMetres = 1.0)).reconstruct(scene.keyframes, scene.pairs)
        val with = SfmBackend(SfmConfig(maxAlignmentRmseMetres = 1.0)).reconstruct(scene.keyframes, scene.pairs)
        assertEquals(PoseSource.SFM, without.poseSource)
        assertEquals(PoseSource.SFM, with.poseSource)
        assertTrue(
            with.alignmentRmseMetres!! < without.alignmentRmseMetres!!,
            "refined ${with.alignmentRmseMetres} vs unrefined ${without.alignmentRmseMetres}",
        )
    }

    @Test
    fun `falls back to ARCore poses when too few keyframes register`() {
        val scene = SyntheticScene.build()
        val r = SfmBackend(SfmConfig(minRegisteredFraction = 1.1)).reconstruct(scene.keyframes, scene.pairs)
        assertEquals(PoseSource.ARCORE, r.poseSource)
        assertNull(r.alignmentRmseMetres)
        assertNotNull(r.fallbackReason)
        assertTrue(pointErrors(scene, r).last() < 1e-3)
    }

    @Test
    fun `fallback policy follows the plan thresholds`() {
        val c = SfmConfig()
        assertNull(FallbackPolicy.reason(20, 24, 0.01, c))
        assertNotNull(FallbackPolicy.reason(14, 24, 0.01, c)) // 58% registered
        assertNotNull(FallbackPolicy.reason(24, 24, 0.031, c))
        assertNotNull(FallbackPolicy.reason(24, 24, null, c))
    }

    @Test
    fun `rotation-only capture fails with a clear error`() {
        val scene = SyntheticScene.build(SyntheticConfig(rotationOnly = true))
        val e = assertFailsWith<ReconstructionException> { SfmBackend().reconstruct(scene.keyframes, scene.pairs) }
        assertTrue(e.message!!.contains("initialisation failed"))
    }

    @Test
    fun `too few keyframes or no matches fail with a clear error`() {
        val scene = SyntheticScene.build()
        assertFailsWith<ReconstructionException> { SfmBackend().reconstruct(scene.keyframes.take(1), scene.pairs) }
        assertFailsWith<ReconstructionException> { SfmBackend().reconstruct(scene.keyframes, emptyList()) }
    }

    @Test
    fun `reports progress for each stage`() {
        val scene = SyntheticScene.build()
        val stages = LinkedHashSet<String>()
        SfmBackend().reconstruct(scene.keyframes, scene.pairs) { s, f ->
            assertTrue(f in 0f..1f)
            stages += s
        }
        assertEquals(listOf(SfmBackend.STAGE_INIT, SfmBackend.STAGE_REGISTER, SfmBackend.STAGE_REFINE, SfmBackend.STAGE_ALIGN), stages.toList())
    }
}
