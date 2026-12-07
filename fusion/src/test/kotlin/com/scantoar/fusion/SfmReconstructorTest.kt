package com.scantoar.fusion

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.SfmConfig
import com.scantoar.shared.FrontEnd
import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionException
import com.scantoar.shared.ScanVolume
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
    fun load() = OpenCvTestSupport.load()

    private val scene = SyntheticScene.build(SyntheticConfig(pixelNoise = 0.5, withDepth = true, depthNoiseMetres = 0.002))

    @Test
    fun `produces a valid object-local model and a complete report`() {
        val stages = ArrayList<String>()
        val result = SfmReconstructor(scene.frontEnd).reconstruct(scene.keyframes, scene.volume) { s, f ->
            assertTrue(f in 0f..1f, "fraction $f for $s")
            if (stages.lastOrNull() != s) stages += s
        }
        val r = result.report
        assertEquals(PoseSource.SFM, r.poseSource)
        assertEquals(scene.keyframes.size, r.totalKeyframes)
        assertTrue(r.registeredKeyframes >= 0.8 * r.totalKeyframes)
        assertTrue(r.sparsePoints > 300)
        assertTrue(r.meanReprojectionErrorPx < 2f)
        assertTrue(r.arAlignmentRmseMetres!! < 0.03f)
        assertTrue(r.processingMs >= 0)
        assertNull(result.model.indices)

        val maxY = (1 until result.model.vertices.size step 3).maxOf { result.model.vertices[it] }
        assertEquals(0.2f, maxY, 0.01f) // box top at the true height
        assertEquals(SfmReconstructor.STAGE_MATCH, stages.first())
        assertTrue(SfmReconstructor.STAGE_DEPTH in stages)
    }

    @Test
    fun `depth densification adds points beyond the sparse cloud`() {
        val dense = SfmReconstructor(scene.frontEnd).reconstructDetailed(scene.keyframes, scene.volume)
        val sparseOnly = SfmReconstructor(scene.frontEnd, depthFusion = null).reconstructDetailed(scene.keyframes, scene.volume)
        assertTrue(dense.diagnostics.densePoints > 1000)
        assertEquals(0, sparseOnly.diagnostics.densePoints)
        assertEquals(
            sparseOnly.result.report.sparsePoints + dense.diagnostics.densePoints,
            dense.result.model.vertices.size / 3,
        )
    }

    @Test
    fun `fallback is reported with its reason`() {
        val d = SfmReconstructor(scene.frontEnd, SfmConfig(minRegisteredFraction = 1.1))
            .reconstructDetailed(scene.keyframes, scene.volume)
        assertEquals(PoseSource.ARCORE, d.result.report.poseSource)
        assertNull(d.result.report.arAlignmentRmseMetres)
        assertNotNull(d.diagnostics.fallbackReason)
    }

    @Test
    fun `an empty scan volume crop is an error, not an empty model`() {
        val far = scene.volume.worldFromObject.copyOf().also { it[12] += 10f }
        assertFailsWith<ReconstructionException> {
            SfmReconstructor(scene.frontEnd).reconstruct(scene.keyframes, ScanVolume(far, scene.volume.sizeMetres)) { _, _ -> }
        }
    }

    @Test
    fun `front-end failures surface as reconstruction exceptions`() {
        val broken = FrontEnd { throw IllegalStateException("matcher crashed") }
        val e = assertFailsWith<ReconstructionException> {
            SfmReconstructor(broken).reconstruct(scene.keyframes, scene.volume) { _, _ -> }
        }
        assertTrue(e.message!!.contains("matcher crashed"))
    }

    @Test
    fun `an interrupted worker cancels between stages`() {
        Thread.currentThread().interrupt()
        try {
            assertFailsWith<CancellationException> {
                SfmReconstructor(scene.frontEnd).reconstruct(scene.keyframes, scene.volume) { _, _ -> }
            }
        } finally {
            Thread.interrupted() // clear the flag for other tests
        }
    }
}
