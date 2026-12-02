package com.scantoar.sfm.backend

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import kotlin.math.acos
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TwoViewInitializerTest {
    @BeforeTest
    fun load() = OpenCvTestSupport.load()

    private fun mapFor(scene: SyntheticScene) =
        SparseMap(scene.keyframes, TrackBuilder.build(scene.keyframes, scene.pairs))

    @Test
    fun `initial pair has parallax and the most inliers`() {
        val scene = SyntheticScene.build()
        val ranked = TwoViewInitializer(SfmConfig()).rankPairs(scene.pairs)
        assertTrue(ranked.isNotEmpty())
        assertTrue(ranked.all { TwoViewInitializer.medianDisplacementPx(it) > 20.0 })
        assertEquals(ranked.maxOf { it.trackIds.size }, ranked.first().trackIds.size)
    }

    @Test
    fun `recovers relative rotation and structure up to scale`() {
        val scene = SyntheticScene.build()
        val map = mapFor(scene)
        assertTrue(TwoViewInitializer(SfmConfig()).initialize(map, scene.pairs))
        assertEquals(2, map.registeredCount)
        assertTrue(map.points.size >= 30)

        val (a, b) = map.poses.indices.filter { map.isRegistered(it) }
        val trueA = scene.trueWorldFromCamera[a].inverse()
        val trueB = scene.trueWorldFromCamera[b].inverse()
        val trueRel = trueB.compose(trueA.inverse())
        val est = map.poses[b]!!
        val dR = est.r * trueRel.r.transpose()
        val angleDeg = Math.toDegrees(acos(((dR[0, 0] + dR[1, 1] + dR[2, 2] - 1) / 2).coerceIn(-1.0, 1.0)))
        assertTrue(angleDeg < 0.1, "rotation error $angleDeg deg")
        assertTrue((est.t.normalized() - trueRel.t.normalized()).norm() < 1e-3, "baseline direction differs")

        // Structure: distances between reconstructed points are a constant multiple of the true ones.
        val pts = map.points.values.toList()
        val scale = (pts[0].position - pts[1].position).norm() /
            (scene.worldPoints[pts[0].trackId] - scene.worldPoints[pts[1].trackId]).norm()
        for (i in 2 until pts.size) {
            val s = (pts[0].position - pts[i].position).norm() /
                (scene.worldPoints[pts[0].trackId] - scene.worldPoints[pts[i].trackId]).norm()
            assertEquals(scale, s, scale * 1e-3)
        }
    }

    @Test
    fun `fails cleanly when the camera only rotates`() {
        val scene = SyntheticScene.build(SyntheticConfig(rotationOnly = true))
        val map = mapFor(scene)
        assertFalse(TwoViewInitializer(SfmConfig()).initialize(map, scene.pairs))
        assertEquals(0, map.registeredCount)
        assertEquals(0, map.points.size)
    }
}
