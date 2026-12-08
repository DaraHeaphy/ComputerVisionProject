package com.scantoar.sfm.frontend

/**
 * One sighting of a keypoint: keypoint number [keypoint] in keyframe [keyframeId].
 * A `data class`, so two Observations with the same numbers are equal and can be
 * used as HashMap keys.
 */
data class Observation(val keyframeId: Int, val keypoint: Int)

/**
 * Groups pairwise matches into "tracks". A track is one physical 3D point and the
 * list of every keyframe pixel where it was seen.
 *
 * WHY
 * Matching only links two images at a time: (frame 1, kp 5) <-> (frame 2, kp 7)
 * and (frame 2, kp 7) <-> (frame 3, kp 9). Dara's triangulation is more accurate
 * when it knows these three sightings are the SAME point, so they get one track id.
 *
 * HOW: union-find (also called disjoint-set)
 * Think of every observation as a person and every match as "these two are in the
 * same group". Union-find keeps a `parent` pointer for each observation. Following
 * parent pointers up from any observation ends at its group's "root", and two
 * observations are in the same group exactly when they have the same root.
 *  - [find] follows the parents up to the root.
 *  - union (inside [add]) joins two groups by pointing one root at the other.
 *
 * A group that contains two DIFFERENT keypoints from the same keyframe is
 * impossible (one point cannot appear twice in one photo), so some match in the
 * chain was wrong. We drop the whole group rather than guess which one.
 */
class TrackBuilder {
    private val parent = HashMap<Observation, Observation>()

    /** Records one verified match. */
    fun add(a: Observation, b: Observation) {
        val rootA = find(a)
        val rootB = find(b)
        if (rootA != rootB) parent[rootA] = rootB // merge the two groups
    }

    /**
     * Returns the track id of every observation that belongs to a valid track.
     * Observations in dropped (inconsistent) tracks are simply not in the map.
     */
    fun build(): Map<Observation, Int> {
        // Collect each group's members under its root.
        val groups = HashMap<Observation, MutableList<Observation>>()
        for (obs in parent.keys) {
            groups.getOrPut(find(obs)) { ArrayList() }.add(obs)
        }

        val trackIdOf = HashMap<Observation, Int>()
        var nextTrackId = 0
        // Sorting makes the ids the same on every run, which makes tests and debugging easier.
        val ordered = groups.values.sortedWith(compareBy({ it.minOf { o -> o.keyframeId } }, { it.minOf { o -> o.keypoint } }))
        for (members in ordered) {
            val keyframesInGroup = members.map { it.keyframeId }.toSet()
            val seenTwiceInOneImage = keyframesInGroup.size < members.size
            if (members.size < 2 || seenTwiceInOneImage) continue
            for (obs in members) trackIdOf[obs] = nextTrackId
            nextTrackId++
        }
        return trackIdOf
    }

    /**
     * Follows parent pointers to the root of [x]'s group. A new observation starts as
     * its own root. On the way back, every visited node is pointed straight at the
     * root ("path compression") so the next search is a single step.
     */
    private fun find(x: Observation): Observation {
        val p = parent.getOrPut(x) { x }
        if (p == x) return x
        val root = find(p)
        parent[x] = root
        return root
    }
}
