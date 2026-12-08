# SfM front end

Turns keyframes into geometrically verified correspondences with multi-view
track ids, the `FrontEnd` seam that the back end consumes.

| Stage | Class | Idea |
| --- | --- | --- |
| Features | `FeatureExtractor` | ORB: FAST corners, intensity-centroid orientation, rotated BRIEF binary descriptors |
| Matching | `DescriptorMatcher` | Brute-force Hamming, k = 2, Lowe ratio test, then one match per keypoint in B |
| Verification | `EssentialVerifier` | Essential matrix with RANSAC on points normalised by each keyframe's intrinsics |
| Tracks | `TrackBuilder` | Union-find over verified matches, keyed by `Observation(keyframeId, keypoint)`; tracks seen twice in one image are dropped |
| Seam | `OpenCvFrontEnd` | Matches each keyframe with its next neighbours; returns `VerifiedPair`s and `PairStats` |

**Suggested reading order:** `FeatureExtraction.kt`, `DescriptorMatching.kt`,
`EssentialVerification.kt`, `TrackBuilder.kt`, then `OpenCvFrontEnd.kt`, which
ties them together. Each file starts with a comment explaining the idea in plain
words before the code.

Helpers: `PhotoKeyframes` turns ordinary photos into keyframes for testing,
and `MatchVisualizer` saves side-by-side match images for the report.

Parameters (`FrontEndParams`): 2000 ORB features, ratio 0.75, 3 neighbours,
1 px RANSAC threshold, 0.999 confidence, at least 30 inliers per pair.

## Tests

```sh
./gradlew :sfm:frontend:test :shared:test
```

This is a plain JVM module, so tests run on a laptop with the desktop OpenCV
build (`org.openpnp:opencv:4.9.0-0`). The app supplies `org.opencv:opencv`
on the phone, and must call `OpenCVLoader.initLocal()` before the front end runs.
The synthetic test renders a textured plane from four cameras and checks every
returned match against the true geometry (99.5% within 3 px).
