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
    fun loadOpenCv() = OpenCvTestSupport.load()

    private fun pointErrorsMetres(scene: SyntheticScene, reconstruction: SparseReconstruction) =
        reconstruction.points.map { (it.position - scene.worldPoints[it.trackId]).length() }.sorted()

    private fun median(values: List<Double>) = values[values.size / 2]

    @Test
    fun `noise-free scan is reconstructed exactly at metric scale`() {
        val scene = SyntheticScene.build()
        val result = SfmBackend().reconstruct(scene.keyframes, scene.pairs)
        assertEquals(PoseSource.SFM, result.poseSource)
        assertEquals(scene.keyframes.size, result.registeredKeyframes)
        assertTrue(pointErrorsMetres(scene, result).last() < 1e-3)
        for ((k, cameraFromWorld) in result.cameraFromWorld.withIndex()) {
            assertTrue((cameraFromWorld!!.inverse().translation - scene.trueWorldFromCamera[k].translation).length() < 1e-3)
        }
    }

    @Test
    fun `noisy scan stays within the plan targets`() {
        val scene = SyntheticScene.build(SyntheticConfig(pixelNoise = 0.5, outlierFraction = 0.02, arPoseNoiseMetres = 0.005))
        val result = SfmBackend().reconstruct(scene.keyframes, scene.pairs)
        assertEquals(PoseSource.SFM, result.poseSource)
        assertTrue(result.registeredKeyframes >= 0.8 * scene.keyframes.size)
        assertTrue(result.alignmentRmseMetres!! < 0.03)
        assertTrue(result.meanReprojectionErrorPx < 2.0)
        assertTrue(median(pointErrorsMetres(scene, result)) < 0.01)
    }

    @Test
    fun `refinement makes noisy reconstructions more accurate`() {
        val scene = SyntheticScene.build(SyntheticConfig(pixelNoise = 1.0, outlierFraction = 0.02))
        val accepting = SfmConfig(maxAlignmentRmseMetres = 1.0)
        val unrefined = SfmBackend(accepting.copy(refinementRounds = 0)).reconstruct(scene.keyframes, scene.pairs)
        val refined = SfmBackend(accepting).reconstruct(scene.keyframes, scene.pairs)
        assertTrue(median(pointErrorsMetres(scene, refined)) < median(pointErrorsMetres(scene, unrefined)))
    }

    @Test
    fun `a keyframe without matches is left out but the scan still succeeds`() {
        val scene = SyntheticScene.build()
        val unmatched = scene.keyframes.last().id
        val pairs = scene.pairs.filter { unmatched != it.keyframeA && unmatched != it.keyframeB }
        val result = SfmBackend().reconstruct(scene.keyframes, pairs)
        assertEquals(PoseSource.SFM, result.poseSource)
        assertEquals(scene.keyframes.size - 1, result.registeredKeyframes)
        assertNull(result.cameraFromWorld.last())
    }

    @Test
    fun `falls back to ARCore poses when most keyframes cannot be registered`() {
        val scene = SyntheticScene.build()
        val matchedIds = scene.keyframes.take(9).map { it.id }.toSet()
        val pairs = scene.pairs.filter { it.keyframeA in matchedIds && it.keyframeB in matchedIds }
        val result = SfmBackend().reconstruct(scene.keyframes, pairs)
        assertEquals(PoseSource.ARCORE, result.poseSource)
        assertNull(result.alignmentRmseMetres)
        assertNotNull(result.fallbackReason)
        assertTrue(pointErrorsMetres(scene, result).last() < 1e-3)
    }

    @Test
    fun `falls back to ARCore poses when they disagree with the SfM trajectory`() {
        val scene = SyntheticScene.build(SyntheticConfig(arPoseNoiseMetres = 0.05))
        val result = SfmBackend().reconstruct(scene.keyframes, scene.pairs)
        assertEquals(PoseSource.ARCORE, result.poseSource)
        assertTrue(result.fallbackReason!!.contains("RMSE"))
    }

    @Test
    fun `unusable captures fail with a reconstruction exception`() {
        val scene = SyntheticScene.build()
        val rotationOnly = SyntheticScene.build(SyntheticConfig(rotationOnly = true))
        assertFailsWith<ReconstructionException> { SfmBackend().reconstruct(rotationOnly.keyframes, rotationOnly.pairs) }
        assertFailsWith<ReconstructionException> { SfmBackend().reconstruct(scene.keyframes.take(1), scene.pairs) }
        assertFailsWith<ReconstructionException> { SfmBackend().reconstruct(scene.keyframes, emptyList()) }
    }
}
