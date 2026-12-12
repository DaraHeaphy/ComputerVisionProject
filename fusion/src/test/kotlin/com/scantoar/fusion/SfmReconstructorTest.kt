package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.SfmConfig
import com.scantoar.shared.FrontEnd
import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.ScanVolume
import com.scantoar.shared.ScannedModel
import java.util.concurrent.CancellationException
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SfmReconstructorTest {
    @BeforeTest
    fun loadOpenCv() = OpenCvTestSupport.load()

    private val scene = SyntheticScene.build(SyntheticConfig(pixelNoise = 0.5, withDepth = true, depthNoiseMetres = 0.002))

    @Test
    fun `produces a valid object-local model and a complete report`() {
        val stages = ArrayList<String>()
        val result = SfmReconstructor(scene.frontEnd).reconstruct(scene.keyframes, scene.volume) { stage, fraction ->
            assertTrue(fraction in 0f..1f, "fraction $fraction for $stage")
            if (stages.lastOrNull() != stage) stages += stage
        }
        val report = result.report
        assertEquals(PoseSource.SFM, report.poseSource)
        assertEquals(scene.keyframes.size, report.totalKeyframes)
        assertTrue(report.registeredKeyframes >= 0.8 * report.totalKeyframes)
        assertTrue(report.sparsePoints > 300)
        assertTrue(report.meanReprojectionErrorPx < 2f)
        assertTrue(report.arAlignmentRmseMetres!! < 0.03f)
        assertTrue(report.processingMs >= 0)
        val triangleIndices = assertNotNull(result.model.indices)
        assertTrue(triangleIndices.size >= 3)
        assertTrue(triangleIndices.all { it in report.sparsePoints until result.model.vertices.size / 3 })

        val maxY = (1 until result.model.vertices.size step 3).maxOf { result.model.vertices[it] }
        assertEquals(0.2f, maxY, 0.01f)
        assertEquals(SfmReconstructor.STAGE_MATCH, stages.first())
        assertTrue(SfmReconstructor.STAGE_DEPTH in stages)
    }

    @Test
    fun `depth densification covers more of the object surface`() {
        val dense = SfmReconstructor(scene.frontEnd).reconstruct(scene.keyframes, scene.volume) { _, _ -> }.model
        val sparseOnly = SfmReconstructor(scene.frontEnd, depthFusion = null).reconstruct(scene.keyframes, scene.volume) { _, _ -> }.model
        assertNull(sparseOnly.indices)
        val coverage = { model: ScannedModel ->
            SceneSurfaces.boxSurfaceCoverage(scene, ColoredPoints(model.vertices, model.colors), radiusMetres = 0.01)
        }
        assertTrue(coverage(dense) > 0.9, "dense coverage ${coverage(dense)}")
        assertTrue(coverage(dense) > coverage(sparseOnly) + 0.1, "sparse ${coverage(sparseOnly)}, dense ${coverage(dense)}")
    }

    @Test
    fun `fallback is reported with its reason`() {
        val detailed = SfmReconstructor(scene.frontEnd, SfmConfig(minRegisteredFraction = 1.1))
            .reconstructWithDiagnostics(scene.keyframes, scene.volume)
        assertEquals(PoseSource.ARCORE, detailed.result.report.poseSource)
        assertNull(detailed.result.report.arAlignmentRmseMetres)
        assertNotNull(detailed.diagnostics.fallbackReason)
    }

    @Test
    fun `an empty scan volume crop is an error, not an empty model`() {
        val tenMetresAway = scene.volume.worldFromObject.copyOf().also { it[12] += 10f }
        assertFailsWith<ReconstructionException> {
            SfmReconstructor(scene.frontEnd).reconstruct(scene.keyframes, ScanVolume(tenMetresAway, scene.volume.sizeMetres)) { _, _ -> }
        }
    }

    @Test
    fun `front-end failures surface as reconstruction exceptions`() {
        val broken = FrontEnd { throw IllegalStateException("matcher crashed") }
        val error = assertFailsWith<ReconstructionException> {
            SfmReconstructor(broken).reconstruct(scene.keyframes, scene.volume) { _, _ -> }
        }
        assertTrue(error.message!!.contains("matcher crashed"))
    }

    @Test
    fun `an interrupted worker cancels between stages`() {
        Thread.currentThread().interrupt()
        try {
            assertFailsWith<CancellationException> {
                SfmReconstructor(scene.frontEnd).reconstruct(scene.keyframes, scene.volume) { _, _ -> }
            }
        } finally {
            // clear the flag so later tests on this thread are not cancelled
            Thread.interrupted()
        }
    }
}
