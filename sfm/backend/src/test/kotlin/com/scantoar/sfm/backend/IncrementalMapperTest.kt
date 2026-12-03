package com.scantoar.sfm.backend

import com.scantoar.fixtures.OpenCvTestSupport
import com.scantoar.fixtures.SyntheticConfig
import com.scantoar.fixtures.SyntheticScene
import com.scantoar.shared.VerifiedPair
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IncrementalMapperTest {
    @BeforeTest
    fun load() = OpenCvTestSupport.load()

    private fun runMapper(scene: SyntheticScene, pairs: List<VerifiedPair> = scene.pairs): SparseMap {
        val map = SparseMap(scene.keyframes, TrackBuilder.build(scene.keyframes, pairs))
        val config = SfmConfig()
        check(TwoViewInitializer(config).initialize(map, pairs))
        IncrementalMapper(config).run(map)
        return map
    }

    private fun meanReprojection(map: SparseMap): Double {
        val errs = map.points.values.flatMap { p -> p.views.map { PointFilter.reprojectionError(p.position, it)!! } }
        return errs.average()
    }

    @Test
    fun `registers every keyframe of a noise-free scan`() {
        val scene = SyntheticScene.build()
        val map = runMapper(scene)
        assertEquals(scene.keyframes.size, map.registeredCount)
        assertTrue(map.points.size > 400, "only ${map.points.size} points")
        assertTrue(meanReprojection(map) < 0.05)
    }

    @Test
    fun `every kept point satisfies the filter in all of its views`() {
        val map = runMapper(SyntheticScene.build(SyntheticConfig(pixelNoise = 0.5)))
        val config = SfmConfig()
        for (p in map.points.values) assertTrue(PointFilter.accepts(p.position, p.views, config))
    }

    @Test
    fun `handles pixel noise and outliers`() {
        val scene = SyntheticScene.build(SyntheticConfig(pixelNoise = 0.5, outlierFraction = 0.02))
        val map = runMapper(scene)
        assertTrue(map.registeredCount >= 0.8 * scene.keyframes.size, "registered ${map.registeredCount}")
        assertTrue(meanReprojection(map) < 1.0, "mean reprojection ${meanReprojection(map)}")
    }

    @Test
    fun `a keyframe with no matches stays unregistered without failing the scan`() {
        val scene = SyntheticScene.build()
        val isolated = scene.keyframes[scene.keyframes.size - 1].id
        val pairs = scene.pairs.filter { it.keyframeA != isolated && it.keyframeB != isolated }
        val map = runMapper(scene, pairs)
        assertEquals(scene.keyframes.size - 1, map.registeredCount)
        assertTrue(!map.isRegistered(scene.keyframes.size - 1))
    }

    @Test
    fun `reports progress up to the registered fraction`() {
        val scene = SyntheticScene.build()
        val map = SparseMap(scene.keyframes, TrackBuilder.build(scene.keyframes, scene.pairs))
        TwoViewInitializer(SfmConfig()).initialize(map, scene.pairs)
        val seen = ArrayList<Float>()
        IncrementalMapper(SfmConfig()).run(map) { seen += it }
        assertTrue(seen.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(1f, seen.last())
    }
}
