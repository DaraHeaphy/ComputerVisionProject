package com.scantoar.sfm.backend

import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe
import com.scantoar.shared.VerifiedPair
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TrackBuilderTest {
    private val intrinsics = Intrinsics(100f, 100f, 50f, 50f, 100, 100)
    private val keyframes = listOf(10, 11, 12).map { id -> Keyframe(id, 0, ByteArray(0), ByteArray(0), intrinsics, FloatArray(16)) }

    @Test
    fun `merges sightings of one track across pairs`() {
        val pairs = listOf(
            VerifiedPair(10, 11, floatArrayOf(1f, 1f), floatArrayOf(2f, 2f), intArrayOf(7)),
            VerifiedPair(11, 12, floatArrayOf(2f, 2f), floatArrayOf(3f, 3f), intArrayOf(7)),
        )
        val track = TrackBuilder.buildTracks(keyframes, pairs).single()
        assertEquals(listOf(Pixel(1.0, 1.0), Pixel(2.0, 2.0), Pixel(3.0, 3.0)), track.observations.map { it.pixel })
    }

    @Test
    fun `drops tracks that claim two different keypoints in one keyframe`() {
        val pairs = listOf(
            VerifiedPair(10, 11, floatArrayOf(1f, 1f), floatArrayOf(2f, 2f), intArrayOf(7)),
            VerifiedPair(11, 12, floatArrayOf(40f, 40f), floatArrayOf(3f, 3f), intArrayOf(7)),
        )
        assertTrue(TrackBuilder.buildTracks(keyframes, pairs).isEmpty())
    }

    @Test
    fun `drops non-finite pixels and ignores unknown keyframes`() {
        val pairs = listOf(
            VerifiedPair(10, 11, floatArrayOf(Float.NaN, 1f), floatArrayOf(2f, 2f), intArrayOf(1)),
            VerifiedPair(10, 99, floatArrayOf(1f, 1f), floatArrayOf(2f, 2f), intArrayOf(2)),
        )
        assertTrue(TrackBuilder.buildTracks(keyframes, pairs).isEmpty())
    }

    @Test
    fun `rejects pairs with inconsistent array lengths`() {
        val bad = VerifiedPair(10, 11, floatArrayOf(1f, 1f, 2f, 2f), floatArrayOf(2f, 2f), intArrayOf(1))
        assertFailsWith<IllegalArgumentException> { TrackBuilder.buildTracks(keyframes, listOf(bad)) }
    }
}
