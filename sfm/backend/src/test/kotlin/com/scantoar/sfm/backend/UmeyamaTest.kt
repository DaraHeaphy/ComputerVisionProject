package com.scantoar.sfm.backend

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import java.util.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UmeyamaTest {
    @BeforeTest
    fun load() = OpenCvTestSupport.load()

    private val truth = Similarity(0.37, Mat3.rotation(Vec3(0.3, 1.0, -0.2), 2.1), Vec3(1.5, -0.4, 2.2))
    private val rng = Random(3)
    private val src = List(12) { Vec3(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian()) }

    @Test
    fun `recovers a known similarity exactly`() {
        val sim = Umeyama.fit(src, src.map(truth::apply))!!
        assertEquals(truth.scale, sim.scale, 1e-9)
        assertTrue((sim.t - truth.t).norm() < 1e-9)
        assertEquals(1.0, sim.r.determinant(), 1e-9)
        assertTrue(Umeyama.rmse(sim, src, src.map(truth::apply)) < 1e-9)
    }

    @Test
    fun `residual reflects noise in the target`() {
        val dst = src.map { truth.apply(it) + Vec3(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian()) * 0.01 }
        val sim = Umeyama.fit(src, dst)!!
        val rmse = Umeyama.rmse(sim, src, dst)
        assertTrue(rmse in 0.005..0.02, "rmse $rmse")
    }

    @Test
    fun `never returns a reflection`() {
        val mirrored = src.map { Vec3(-it.x, it.y, it.z) }
        val sim = Umeyama.fit(src, mirrored)!!
        assertEquals(1.0, sim.r.determinant(), 1e-9)
    }

    @Test
    fun `rejects degenerate input`() {
        assertNull(Umeyama.fit(src.take(2), src.take(2)))
        val line = List(5) { Vec3(it.toDouble(), 0.0, 0.0) }
        assertNull(Umeyama.fit(line, line))
    }

    @Test
    fun `transformed poses see transformed points at the same pixels`() {
        val pose = Rigid(Mat3.rotation(Vec3(1.0, 0.0, 0.0), 0.4), Vec3(0.1, 0.2, 3.0))
        val p = Vec3(0.2, -0.1, 0.5)
        val before = pose.apply(p)
        val after = truth.transformPose(pose).apply(truth.apply(p))
        // Same direction, scaled depth: identical projection.
        assertTrue((after - before * truth.scale).norm() < 1e-9)
    }
}
