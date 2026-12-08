# SfM back end and fusion (Dara)

This covers two Gradle modules: `:sfm:backend` (structure from motion) and `:fusion`
(model assembly, depth fusion, the `Reconstructor` implementation and metrics). Both
are plain Kotlin/JVM, so they build and test on a laptop without a phone. The app
depends on them and supplies Android OpenCV at runtime. Tests use the desktop OpenCV
build (`org.openpnp:opencv`), which exposes the same `org.opencv.*` API.

```sh
./gradlew :sfm:backend:test :fusion:test   # 67 unit tests, no phone or Android SDK needed
./gradlew :fusion:benchmark                # prints the results table below
```

## Pipeline and where it lives

| Stage | Code | What it does |
|---|---|---|
| Tracks | `TrackBuilder` | Merges the front end's `VerifiedPair`s into multi-view tracks by track ID. Drops inconsistent tracks (two keypoints in one keyframe, non-finite pixels). |
| Initial pair | `TwoViewInitializer` | Ranks pairs with median displacement > 20 px by inlier count. Recovers the relative pose with `findEssentialMat` (RANSAC) and `recoverPose` on normalised coordinates, then triangulates. Tries up to 10 pairs. |
| Triangulation | `Triangulation`, `PointFilter` | Linear multi-view DLT. A point is kept only if it is in front of every camera, reprojects within 2 px in every view it keeps, and has a triangulation angle of at least 2°. A failing point retries without its worst view. |
| Registration | `IncrementalMapper` | Repeatedly registers the unregistered keyframe that sees the most 3D points, using `solvePnPRansac` (EPnP, ≥ 20 inliers) and then `solvePnPRefineLM`. Triangulates newly visible tracks. A keyframe that fails is retried only once it sees more points. |
| Refinement | `AlternatingRefiner` | Three rounds of: refine every pose with LM PnP, then re-triangulate every track. A cheap stand-in for bundle adjustment (still a stretch goal). |
| Metric alignment | `Umeyama`, `Similarity` | Fits a similarity from SfM camera centres to ARCore camera centres (reflection-safe Umeyama). The RMSE is reported as pose agreement. |
| Fallback | `FallbackPolicy`, `SfmBackend` | Uses ARCore poses and triangulates all tracks directly when initialisation fails, fewer than 60 % of keyframes register, or the RMSE exceeds 3 cm. The reason appears in the diagnostics. |
| Assembly | `ModelAssembler`, `VolumeCrop` | Moves points into the scan-volume frame (origin at bottom centre, metric scale kept) and crops them to the box above the support plane. Colours each point from its earliest observing keyframe. |
| Depth fusion | `DepthFusion`, `VoxelGrid` | Back-projects raw depth with the chosen pose, skipping confidence < 0.5. Fuses confidence-weighted position and colour into a sparse 1 cm voxel hash, capped at 200,000 voxels. Keeps voxels seen by at least two keyframes. |
| Validation | `ModelValidator` | Enforces the `ScannedModel` contract. An empty model is an exception. |
| Entry point | `SfmReconstructor` | Implements `Reconstructor`. Runs everything above, reports progress per stage, and fills `ReconstructionReport`. `reconstructDetailed` also returns diagnostics: fallback reason, median and maximum reprojection error, dense point count, and per-stage timings. |
| Metrics | `ModelMetrics` | Trimmed bounds, width/height/depth comparable to ruler measurements, and relative errors. |

All thresholds live in `SfmConfig` and `DepthFusionConfig`, with plan values as defaults.

## Using it from the app (YOURNAME)

```kotlin
OpenCVLoader.initLocal()                                  // once, before reconstructing
val reconstructor = SfmReconstructor(frontEnd)            // frontEnd = Nanda's FrontEnd
val result = executor.submit<ReconstructionResult> {      // single-thread executor
    reconstructor.reconstruct(keyframes, volume) { stage, fraction -> postProgress(stage, fraction) }
}
```

- Failures throw `ReconstructionException` with a readable message. That includes exceptions thrown inside the front end.
- `future.cancel(true)` interrupts the worker. The reconstruction stops at the next stage boundary with a `CancellationException`.
- Stage names reported through progress, in order: `Matching features`, `Initialising`, `Registering views`, `Refining poses and points`, `Aligning to AR world` (or `Triangulating with ARCore poses`), `Assembling model`, `Fusing depth` (only when depth exists), `Validating model`.

## What the back end expects from `FrontEnd` (Nanda)

- `keyframeA` and `keyframeB` are `Keyframe.id` values, not list indices.
- Pixels are in the keyframe's own image (`intrinsics` resolution, sensor orientation).
- A track ID means the same physical point in every pair it appears in, so the union-find IDs must be global across pairs.
- Pairs with unknown keyframe IDs are ignored. Mismatched array lengths are an error.

## Synthetic benchmark

The test scene is a 20 cm textured box on a table, offset and rotated in an ARCore-like world. It is photographed by 24 cameras on a 240° arc at 55 cm, at 320×240 resolution. Every case except "Noise-free" adds 2 % random outlier matches and 3 mm of ARCore position noise. Dimension error uses 1 %-trimmed bounds of points more than 1 cm above the table. Seeds are fixed, so the numbers are reproducible; times vary by machine.

| Scenario | Pose source | Registered | Sparse pts | Dense pts | Mean / median reproj. (px) | Pose RMSE (cm) | Dimension error W/H/D (%) |
|---|---|---:|---:|---:|---:|---:|---:|
| Noise-free | SFM | 24/24 | 661 | 0 | 0.00 / 0.00 | 0.00 | 0.0 / 0.0 / 0.0 |
| 0.5 px noise | SFM | 24/24 | 660 | 0 | 0.60 / 0.56 | 0.48 | 1.1 / 0.6 / 0.7 |
| 1.0 px noise | SFM | 24/24 | 606 | 0 | 1.03 / 1.01 | 1.37 | 4.2 / 0.8 / 1.8 |
| 2.0 px noise | ARCORE (RMSE 4.9 cm) | 24/24 | 641 | 0 | 1.11 / 1.12 | – | 6.0 / 2.1 / 5.2 |
| ARCore pose noise 1 cm | SFM | 24/24 | 661 | 0 | 0.60 / 0.56 | 1.49 | 1.2 / 2.0 / 0.5 |
| ARCore pose noise 3 cm | ARCORE (RMSE 4.5 cm) | 24/24 | 522 | 0 | 0.91 / 0.88 | – | 71.2 / 15.3 / 62.8 |
| 8 keyframes | SFM | 8/8 | 486 | 0 | 0.59 / 0.54 | 0.68 | 1.2 / 0.0 / 2.5 |
| Low texture (15 pts/face) | SFM | 24/24 | 80 | 0 | 0.57 / 0.53 | 0.59 | 0.4 / 0.7 / 1.4 |
| Forced known-pose fallback | ARCORE | 24/24 | 660 | 0 | 1.06 / 1.05 | – | 1.5 / 1.3 / 2.1 |
| Depth fusion, 1 cm voxels | SFM | 24/24 | 605 | 4048 | 0.60 / 0.56 | 0.50 | 2.8 / 0.5 / 1.7 |
| Depth fusion, 2 cm voxels | SFM | 24/24 | 605 | 1165 | 0.60 / 0.56 | 0.50 | 2.3 / 0.4 / 1.6 |
| Rotation-only capture | fails with a clear error | – | – | – | – | – | – |

What the numbers show:

- Without the alternating refinement, 1 px noise gave 2.5 cm pose RMSE. With it, 1.4 cm.
- **The 3 cm RMSE check cannot tell ARCore noise from SfM error.** With 3 cm of ARCore noise, the SfM trajectory was fine, but the check failed on the noisy reference and fell back to the noisy ARCore poses, which gave the worst model in the table. Tune `maxAlignmentRmseMetres` against real ARCore data before trusting the fallback decision.
- A single badly triangulated point can wreck a max-minus-min dimension (one 2-view table point gave 43 % error before trimming). Always report trimmed dimensions.

## Choices beyond the plan

- **Registration order:** most visible points first (next-best view) rather than capture order. This is more robust when a keyframe in the middle of the sequence is weak.
- **Triangulation angle:** measured between the *observed* viewing rays, not between rays to the triangulated point. With rotation-only capture, DLT returns the shared camera centre itself, and rays to it gave a meaningless 173°. Observed rays correctly give 0°.
- **Minimum depth:** 5 cm in the metric frame, which removes the remaining degenerate points from rotation-only capture.
- **Dropping the worst view:** points that fail the 2 px rule retry without their worst view, instead of being discarded.

## Known limitations

- No bundle adjustment and no lens distortion model. ARCore CPU-image intrinsics are treated as an undistorted pinhole.
- Points seen in only two views are the least accurate.
- Table points inside the scan volume are kept, as the plan specifies; they only affect metrics, which skip points within 1 cm of the plane.
- Tested on synthetic data only so far. The recorded fixture and Nanda's `FrontEnd` are the next real-data check.
