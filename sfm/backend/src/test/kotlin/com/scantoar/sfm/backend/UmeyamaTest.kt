package com.scantoar.sfm.backend

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.sfm.backend.math.Vec3
import java.util.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UmeyamaTest {
    private val truth = Similarity(0.37, Mat3.rotationAbout(Vec3(0.3, 1.0, -0.2), 2.1), Vec3(1.5, -0.4, 2.2))
    private val random = Random(3)
    private val source = List(12) { Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()) }

    @BeforeTest
    fun loadOpenCv() = OpenCvTestSupport.load()

    @Test
    fun `recovers a known similarity exactly`() {
        val target = source.map(truth::transform)
        val fitted = Umeyama.fitSimilarity(source, target)!!
        assertEquals(truth.scale, fitted.scale, 1e-9)
        assertTrue(Umeyama.rootMeanSquareError(fitted, source, target) < 1e-9)
    }

    @Test
    fun `residual reflects noise in the target`() {
        val target = source.map { truth.transform(it) + Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()) * 0.01 }
        val rmse = Umeyama.rootMeanSquareError(Umeyama.fitSimilarity(source, target)!!, source, target)
        assertTrue(rmse in 0.005..0.02, "rmse $rmse")
    }

    @Test
    fun `never fits a reflection`() {
        val mirrored = source.map { Vec3(-it.x, it.y, it.z) }
        assertEquals(1.0, Umeyama.fitSimilarity(source, mirrored)!!.rotation.determinant(), 1e-9)
    }

    @Test
    fun `rejects too few or collinear points`() {
        assertNull(Umeyama.fitSimilarity(source.take(2), source.take(2)))
        val line = List(5) { Vec3(it.toDouble(), 0.0, 0.0) }
        assertNull(Umeyama.fitSimilarity(line, line))
    }

    @Test
    fun `transformed cameras see transformed points at the same pixels`() {
        val cameraFromSource = RigidTransform(Mat3.rotationAbout(Vec3(1.0, 0.0, 0.0), 0.4), Vec3(0.1, 0.2, 3.0))
        val point = Vec3(0.2, -0.1, 0.5)
        val before = cameraFromSource.transform(point)
        val after = truth.transformCameraPose(cameraFromSource).transform(truth.transform(point))
        // same direction from the camera, only the depth scales
        assertTrue((after - before * truth.scale).length() < 1e-9)
    }
}
