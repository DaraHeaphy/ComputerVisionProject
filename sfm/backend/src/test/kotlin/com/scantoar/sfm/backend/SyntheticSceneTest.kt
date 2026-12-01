package com.scantoar.sfm.backend

import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.sfm.backend.math.Rigid
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks that the synthetic fixture is self-consistent, so other tests can trust it. */
class SyntheticSceneTest {
    private val scene = SyntheticScene.build()

    @Test
    fun `noise-free observations reproject exactly through the true cameras`() {
        val cams = scene.trueCameras()
        val tracks = TrackBuilder.build(scene.keyframes, scene.pairs)
        assertTrue(tracks.size > 300, "expected many tracks, got ${tracks.size}")
        for (t in tracks) for (o in t.observations) {
            val px = cams[o.keyframe].project(scene.worldPoints[t.id])!!
            assertTrue(hypot(px.u - o.pixel.u, px.v - o.pixel.v) < 1e-3)
        }
    }

    @Test
    fun `every keyframe takes part in at least one pair`() {
        val ids = scene.pairs.flatMap { listOf(it.keyframeA, it.keyframeB) }.toSet()
        assertEquals(scene.keyframes.map { it.id }.toSet(), ids)
    }

    @Test
    fun `ARCore pose equals the true pose when no noise is configured`() {
        for ((k, kf) in scene.keyframes.withIndex()) {
            val ar = Rigid.fromColumnMajor(kf.arWorldFromCamera)
            assertTrue((ar.t - scene.trueWorldFromCamera[k].t).norm() < 1e-5)
        }
    }

    @Test
    fun `true cameras look at the object`() {
        for (cam in scene.trueCameras()) {
            val centre = scene.worldFromObject.apply(com.scantoar.sfm.backend.math.Vec3(0.0, 0.1, 0.0))
            assertTrue(cam.toCamera(centre).z > 0.3)
        }
    }

    @Test
    fun `depth frames hold mostly valid depth at the configured resolution`() {
        val withDepth = SyntheticScene.build(SyntheticConfig(withDepth = true))
        val d = withDepth.keyframes[0].depth!!
        assertEquals(80 * 60, d.depthMm.size)
        val valid = d.depthMm.count { it.toInt() != 0 }
        assertTrue(valid > d.depthMm.size / 2, "only $valid valid depth pixels")
    }
}
