package com.scantoar.sfm.frontend

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Small hand-made cases for the union-find track builder. No OpenCV needed. */
class TrackBuilderTest {
    @Test
    fun chainsAcrossThreeViewsBecomeOneTrack() {
        // Keypoint 5 in frame 0 matches keypoint 7 in frame 1,
        // which matches keypoint 9 in frame 2. All three are one 3D point.
        val tracks = TrackBuilder()
        tracks.add(Observation(0, 5), Observation(1, 7))
        tracks.add(Observation(1, 7), Observation(2, 9))

        val trackIdOf = tracks.build()

        val id = trackIdOf.getValue(Observation(0, 5))
        assertEquals(id, trackIdOf[Observation(1, 7)])
        assertEquals(id, trackIdOf[Observation(2, 9)])
        assertEquals(1, trackIdOf.values.toSet().size, "exactly one track expected")
    }

    @Test
    fun trackWithTwoKeypointsInOneImageIsDropped() {
        val tracks = TrackBuilder()
        tracks.add(Observation(0, 1), Observation(1, 1))
        // Now keypoints 1 AND 2 of frame 0 would be the same 3D point. Impossible,
        // so one of these matches is wrong and the whole group must be dropped.
        tracks.add(Observation(1, 1), Observation(0, 2))
        // An unrelated, valid track that must survive.
        tracks.add(Observation(3, 4), Observation(4, 4))

        val trackIdOf = tracks.build()

        assertNull(trackIdOf[Observation(0, 1)])
        assertNull(trackIdOf[Observation(0, 2)])
        assertNull(trackIdOf[Observation(1, 1)])
        assertEquals(0, trackIdOf[Observation(3, 4)], "the surviving track gets id 0")
        assertEquals(0, trackIdOf[Observation(4, 4)])
    }

    @Test
    fun trackIdsAreTheSameWhateverOrderMatchesArrive() {
        val first = TrackBuilder()
        first.add(Observation(0, 1), Observation(1, 1))
        first.add(Observation(2, 3), Observation(3, 3))

        val second = TrackBuilder()
        second.add(Observation(3, 3), Observation(2, 3))
        second.add(Observation(1, 1), Observation(0, 1))

        assertEquals(first.build(), second.build())
    }
}
