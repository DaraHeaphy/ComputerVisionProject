package com.scantoar.sfm.frontend

data class KeypointObservation(val keyframeId: Int, val keypointIndex: Int)

/**
 * Joins pairwise matches into tracks: all observations of one physical point across keyframes.
 * Uses union-find. A track containing two different keypoints from the same keyframe is
 * impossible (one point cannot appear twice in one image), so some match in it is wrong and
 * the whole track is dropped.
 */
class KeypointTrackBuilder {
    private val parentObservationInUnionFind = HashMap<KeypointObservation, KeypointObservation>()

    fun recordVerifiedMatch(observationInImageA: KeypointObservation, observationInImageB: KeypointObservation) {
        val groupRepresentativeOfA = findGroupRepresentative(observationInImageA)
        val groupRepresentativeOfB = findGroupRepresentative(observationInImageB)
        if (groupRepresentativeOfA != groupRepresentativeOfB) {
            parentObservationInUnionFind[groupRepresentativeOfA] = groupRepresentativeOfB
        }
    }

    /** Observations in dropped tracks are absent from the returned map. Ids do not depend on insertion order. */
    fun assignTrackIdsToConsistentTracks(): Map<KeypointObservation, Int> {
        val observationsByGroupRepresentative = HashMap<KeypointObservation, MutableList<KeypointObservation>>()
        for (observation in parentObservationInUnionFind.keys) {
            observationsByGroupRepresentative.getOrPut(findGroupRepresentative(observation)) { ArrayList() }
                .add(observation)
        }

        val groupsInDeterministicOrder = observationsByGroupRepresentative.values.sortedWith(
            compareBy(
                { observationsInGroup -> observationsInGroup.minOf { it.keyframeId } },
                { observationsInGroup -> observationsInGroup.minOf { it.keypointIndex } },
            ),
        )

        val trackIdByObservation = HashMap<KeypointObservation, Int>()
        var nextTrackId = 0
        for (observationsInGroup in groupsInDeterministicOrder) {
            if (!isConsistentTrack(observationsInGroup)) continue
            for (observation in observationsInGroup) trackIdByObservation[observation] = nextTrackId
            nextTrackId++
        }
        return trackIdByObservation
    }

    private fun isConsistentTrack(observationsInGroup: List<KeypointObservation>): Boolean {
        val distinctKeyframeCount = observationsInGroup.map { it.keyframeId }.toSet().size
        val seenInAtLeastTwoKeyframes = observationsInGroup.size >= 2
        val neverTwiceInOneKeyframe = distinctKeyframeCount == observationsInGroup.size
        return seenInAtLeastTwoKeyframes && neverTwiceInOneKeyframe
    }

    // Path compression: every visited observation is re-pointed straight at the representative.
    private fun findGroupRepresentative(observation: KeypointObservation): KeypointObservation {
        val parentObservation = parentObservationInUnionFind.getOrPut(observation) { observation }
        if (parentObservation == observation) return observation
        val groupRepresentative = findGroupRepresentative(parentObservation)
        parentObservationInUnionFind[observation] = groupRepresentative
        return groupRepresentative
    }
}
