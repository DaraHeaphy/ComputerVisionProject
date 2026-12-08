package com.scantoar.sfm.frontend

import com.scantoar.shared.Intrinsics
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point

/**
 * Throws away matches that look right but are geometrically impossible.
 *
 * THE IDEA
 * When one camera moves around a still object, a point seen at pixel p_A in the
 * first image cannot appear just anywhere in the second image: it must lie on a
 * particular line there (the "epipolar line"). All these constraints are captured
 * by one 3x3 matrix E, the essential matrix:
 *
 *     x_B^T * E * x_A = 0      for every correct match
 *
 * where x = K^-1 * (u, v, 1) is the pixel converted to "normalised" camera
 * coordinates (see [normalise]). E encodes the rotation and the direction of
 * movement between the two views, which is why Dara can later recover the camera
 * motion from the same data.
 *
 * RANSAC (RANdom SAmple Consensus)
 * We do not know E, and some matches are wrong. RANSAC repeats:
 *   1. pick 5 random matches (the minimum that determines E),
 *   2. compute E from them,
 *   3. count how many of ALL matches agree with this E (within a tolerance).
 * The E with the most agreeing matches wins; the matches that agree with it are
 * the "inliers", and everything else is thrown away. Because a wrong match almost
 * never agrees with the right model, a few bad matches cannot fool it.
 */
class EssentialVerifier(private val params: FrontEndParams = FrontEndParams()) {

    /**
     * Returns the matches that agree with the best essential matrix, or an empty
     * list if the pair should be rejected (too few matches survive).
     */
    fun inliers(
        matches: List<Match>,
        featuresA: Features, intrinsicsA: Intrinsics,
        featuresB: Features, intrinsicsB: Intrinsics,
    ): List<Match> {
        if (matches.size < params.minInliers) return emptyList()

        val pointsA = MatOfPoint2f(*Array(matches.size) { i -> normalise(featuresA, matches[i].indexA, intrinsicsA) })
        val pointsB = MatOfPoint2f(*Array(matches.size) { i -> normalise(featuresB, matches[i].indexB, intrinsicsB) })

        // Because the points are already normalised, the camera matrix we pass is the identity.
        // That also lets the two images have different intrinsics.
        val identity = Mat.eye(3, 3, CvType.CV_64F)

        // The tolerance has to be in normalised units too. Dividing pixels by the focal
        // length converts them (1 px at f = 800 px is 1/800 in normalised units).
        val meanFocal = (intrinsicsA.fx + intrinsicsA.fy + intrinsicsB.fx + intrinsicsB.fy) / 4.0
        val threshold = params.ransacThresholdPx / meanFocal

        // After the call, inlierMask holds one byte per match: 1 = inlier, 0 = outlier.
        val inlierMask = Mat()
        val e = Calib3d.findEssentialMat(
            pointsA, pointsB, identity, Calib3d.RANSAC,
            params.ransacConfidence, threshold,
            MAX_RANSAC_ITERATIONS, // OpenCV's Java API only offers the mask argument together with this one
            inlierMask,
        )

        val result = ArrayList<Match>()
        if (!e.empty() && !inlierMask.empty()) {
            val flags = ByteArray(matches.size)
            inlierMask.get(0, 0, flags)
            for (i in matches.indices) {
                if (flags[i].toInt() != 0) result.add(matches[i])
            }
        }

        // Free the native memory of every Mat we created.
        pointsA.release(); pointsB.release(); identity.release(); inlierMask.release(); e.release()

        return if (result.size >= params.minInliers) result else emptyList()
    }

    /**
     * Converts a pixel (u, v) into normalised camera coordinates:
     *     x = (u - cx) / fx,   y = (v - cy) / fy
     * This removes the effect of the lens (focal length) and the image centre, so the
     * result is the direction of the ray through that pixel, as if the camera had
     * focal length 1 and its centre at (0, 0). This is the K^-1 * (u, v, 1) above.
     */
    private fun normalise(features: Features, index: Int, k: Intrinsics): Point {
        val x = (features.u(index) - k.cx) / k.fx
        val y = (features.v(index) - k.cy) / k.fy
        return Point(x.toDouble(), y.toDouble())
    }

    private companion object {
        /** OpenCV's own default number of RANSAC rounds. */
        const val MAX_RANSAC_ITERATIONS = 1000
    }
}
