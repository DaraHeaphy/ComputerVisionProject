package com.scantoar.sfm.frontend

import com.scantoar.shared.Keyframe
import com.scantoar.shared.VerifiedPair
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/**
 * Draws the verified matches of one pair as a figure for the report and slides:
 * image A on the left, image B on the right, and a line joining each match.
 *
 * Only every [step]-th match is drawn; with hundreds of lines the figure is just a blur.
 */
object MatchVisualizer {
    // OpenCV stores colours as Blue, Green, Red (not RGB!), 0 to 255 each.
    private val LINE_COLOUR = Scalar(0.0, 255.0, 0.0)     // green
    private val TEXT_COLOUR = Scalar(255.0, 255.0, 255.0) // white

    fun draw(a: Keyframe, b: Keyframe, pair: VerifiedPair, step: Int = 4): Mat {
        require(pair.keyframeA == a.id && pair.keyframeB == b.id) { "Pair does not belong to these keyframes" }

        // hconcat ("horizontal concatenate") needs both images to have the same height,
        // so the shorter one gets black rows added at the bottom.
        val height = maxOf(a.intrinsics.height, b.intrinsics.height)
        val left = toBgrWithHeight(a, height)
        val right = toBgrWithHeight(b, height)
        val canvas = Mat()
        Core.hconcat(listOf(left, right), canvas)

        // A pixel in image B sits this many pixels further right on the canvas.
        val offsetX = left.cols().toDouble()

        val matchCount = pair.trackIds.size
        for (k in 0 until matchCount step step) {
            // pixelsA/pixelsB are flat arrays: u0, v0, u1, v1, ... so match k is at 2k and 2k+1.
            val pointA = Point(pair.pixelsA[2 * k].toDouble(), pair.pixelsA[2 * k + 1].toDouble())
            val pointB = Point(pair.pixelsB[2 * k] + offsetX, pair.pixelsB[2 * k + 1].toDouble())
            Imgproc.line(canvas, pointA, pointB, LINE_COLOUR, 1, Imgproc.LINE_AA) // LINE_AA = anti-aliased
            Imgproc.circle(canvas, pointA, 3, LINE_COLOUR, 1, Imgproc.LINE_AA)
            Imgproc.circle(canvas, pointB, 3, LINE_COLOUR, 1, Imgproc.LINE_AA)
        }

        Imgproc.putText(
            canvas, "kf ${a.id} - kf ${b.id}: $matchCount verified matches", Point(12.0, 32.0),
            Imgproc.FONT_HERSHEY_SIMPLEX, 0.9, TEXT_COLOUR, 2,
        )
        left.release()
        right.release()
        return canvas
    }

    /** Draws the figure and writes it to [path] (.png or .jpg). Returns false if OpenCV could not write it. */
    fun save(a: Keyframe, b: Keyframe, pair: VerifiedPair, path: String, step: Int = 4): Boolean {
        val image = draw(a, b, pair, step)
        val ok = Imgcodecs.imwrite(path, image)
        image.release()
        return ok
    }

    /** Keyframes store RGB, but OpenCV drawing and imwrite expect BGR. Pads the bottom to [height]. */
    private fun toBgrWithHeight(kf: Keyframe, height: Int): Mat {
        val rgb = rgbMat(kf)
        val bgr = Mat()
        Imgproc.cvtColor(rgb, bgr, Imgproc.COLOR_RGB2BGR)
        rgb.release()
        if (bgr.rows() == height) return bgr

        val padded = Mat()
        val missingRows = height - bgr.rows()
        Core.copyMakeBorder(bgr, padded, 0, missingRows, 0, 0, Core.BORDER_CONSTANT, Scalar(0.0, 0.0, 0.0))
        bgr.release()
        return padded
    }
}
