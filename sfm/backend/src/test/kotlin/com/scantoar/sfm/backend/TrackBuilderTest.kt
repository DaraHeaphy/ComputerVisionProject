package com.scantoar.sfm.backend

import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe
import com.scantoar.shared.VerifiedPair
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TrackBuilderTest {
    private val k = Intrinsics(100f, 100f, 50f, 50f, 100, 100)
    private fun kf(id: Int) = Keyframe(id, 0, ByteArray(0), ByteArray(0), k, FloatArray(16))
    private val keyframes = listOf(kf(10), kf(11), kf(12))

    @Test
    fun `merges sightings of one track across pairs and maps ids to indices`() {
        val pairs = listOf(
            VerifiedPair(10, 11, floatArrayOf(1f, 1f), floatArrayOf(2f, 2f), intArrayOf(7)),
            VerifiedPair(11, 12, floatArrayOf(2f, 2f), floatArrayOf(3f, 3f), intArrayOf(7)),
        )
        val tracks = TrackBuilder.build(keyframes, pairs)
        assertEquals(1, tracks.size)
        assertEquals(listOf(0, 1, 2), tracks[0].observations.map { it.keyframe })
        assertEquals(Pixel(3.0, 3.0), tracks[0].observationIn(2)!!.pixel)
    }

    @Test
    fun `drops tracks with two different keypoints in one keyframe`() {
        val pairs = listOf(
            VerifiedPair(10, 11, floatArrayOf(1f, 1f), floatArrayOf(2f, 2f), intArrayOf(7)),
            VerifiedPair(11, 12, floatArrayOf(40f, 40f), floatArrayOf(3f, 3f), intArrayOf(7)),
        )
        assertEquals(0, TrackBuilder.build(keyframes, pairs).size)
    }

    @Test
    fun `drops non-finite pixels and ignores unknown keyframes`() {
        val pairs = listOf(
            VerifiedPair(10, 11, floatArrayOf(Float.NaN, 1f), floatArrayOf(2f, 2f), intArrayOf(1)),
            VerifiedPair(10, 99, floatArrayOf(1f, 1f), floatArrayOf(2f, 2f), intArrayOf(2)),
        )
        assertEquals(0, TrackBuilder.build(keyframes, pairs).size)
    }

    @Test
    fun `rejects inconsistent array lengths`() {
        val bad = VerifiedPair(10, 11, floatArrayOf(1f, 1f, 2f, 2f), floatArrayOf(2f, 2f), intArrayOf(1))
        assertFailsWith<IllegalArgumentException> { TrackBuilder.build(keyframes, listOf(bad)) }
    }
}
