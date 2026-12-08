package com.scantoar.sfm.frontend

import com.scantoar.shared.Keyframe
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc

/** Saves "image A | image B" with a line joining each match, for the report. */
object MatchImageWriter {
    // OpenCV colours are in blue, green, red order.
    private val MATCH_LINE_COLOUR_GREEN = Scalar(0.0, 255.0, 0.0)
    private val CAPTION_COLOUR_WHITE = Scalar(255.0, 255.0, 255.0)
    private val PADDING_COLOUR_BLACK = Scalar(0.0, 0.0, 0.0)
    private const val MATCH_CIRCLE_RADIUS_PIXELS = 3
    private const val LINE_THICKNESS_PIXELS = 1

    fun saveKeypointMatchesSideBySide(
        keyframeA: Keyframe,
        keypointsInImageA: DetectedKeypoints,
        keyframeB: Keyframe,
        keypointsInImageB: DetectedKeypoints,
        keypointMatches: List<KeypointMatch>,
        outputImagePath: String,
        drawEveryNthMatch: Int = 4,
    ): Boolean {
        val matchedPixelCoordinatesInA = FloatArray(keypointMatches.size * 2)
        val matchedPixelCoordinatesInB = FloatArray(keypointMatches.size * 2)
        for ((matchIndex, match) in keypointMatches.withIndex()) {
            matchedPixelCoordinatesInA[2 * matchIndex] =
                keypointsInImageA.pixelColumnOfKeypoint(match.keypointIndexInImageA)
            matchedPixelCoordinatesInA[2 * matchIndex + 1] =
                keypointsInImageA.pixelRowOfKeypoint(match.keypointIndexInImageA)
            matchedPixelCoordinatesInB[2 * matchIndex] =
                keypointsInImageB.pixelColumnOfKeypoint(match.keypointIndexInImageB)
            matchedPixelCoordinatesInB[2 * matchIndex + 1] =
                keypointsInImageB.pixelRowOfKeypoint(match.keypointIndexInImageB)
        }
        return saveMatchedPixelsSideBySide(
            keyframeA,
            matchedPixelCoordinatesInA,
            keyframeB,
            matchedPixelCoordinatesInB,
            outputImagePath,
            drawEveryNthMatch,
        )
    }

    /** Pixel arrays use the flat column, row, column, row ... layout of `VerifiedPair`. */
    fun saveMatchedPixelsSideBySide(
        keyframeA: Keyframe,
        matchedPixelCoordinatesInA: FloatArray,
        keyframeB: Keyframe,
        matchedPixelCoordinatesInB: FloatArray,
        outputImagePath: String,
        drawEveryNthMatch: Int = 4,
    ): Boolean {
        val sideBySideImage = drawMatchedPixelsSideBySide(
            keyframeA, matchedPixelCoordinatesInA, keyframeB, matchedPixelCoordinatesInB, drawEveryNthMatch,
        )
        try {
            return Imgcodecs.imwrite(outputImagePath, sideBySideImage)
        } finally {
            sideBySideImage.release()
        }
    }

    fun drawMatchedPixelsSideBySide(
        keyframeA: Keyframe,
        matchedPixelCoordinatesInA: FloatArray,
        keyframeB: Keyframe,
        matchedPixelCoordinatesInB: FloatArray,
        drawEveryNthMatch: Int = 4,
    ): Mat {
        require(matchedPixelCoordinatesInA.size == matchedPixelCoordinatesInB.size) { "Both images need one pixel per match" }
        require(drawEveryNthMatch >= 1) { "drawEveryNthMatch must be at least 1" }

        val commonHeight = maxOf(keyframeA.intrinsics.height, keyframeB.intrinsics.height)
        val imageAInBgrOrder = convertKeyframeToBgrMatPaddedToHeight(keyframeA, commonHeight)
        val imageBInBgrOrder = convertKeyframeToBgrMatPaddedToHeight(keyframeB, commonHeight)
        val sideBySideImage = Mat()
        try {
            Core.hconcat(listOf(imageAInBgrOrder, imageBInBgrOrder), sideBySideImage)
        } finally {
            imageAInBgrOrder.release()
            imageBInBgrOrder.release()
        }
        val horizontalOffsetOfImageB = keyframeA.intrinsics.width.toDouble()

        val matchCount = matchedPixelCoordinatesInA.size / 2
        for (matchIndex in 0 until matchCount step drawEveryNthMatch) {
            val pixelInImageA = Point(
                matchedPixelCoordinatesInA[2 * matchIndex].toDouble(),
                matchedPixelCoordinatesInA[2 * matchIndex + 1].toDouble(),
            )
            val pixelInImageBOnCanvas = Point(
                matchedPixelCoordinatesInB[2 * matchIndex] + horizontalOffsetOfImageB,
                matchedPixelCoordinatesInB[2 * matchIndex + 1].toDouble(),
            )
            Imgproc.line(
                sideBySideImage,
                pixelInImageA,
                pixelInImageBOnCanvas,
                MATCH_LINE_COLOUR_GREEN,
                LINE_THICKNESS_PIXELS,
                Imgproc.LINE_AA
            )
            Imgproc.circle(
                sideBySideImage,
                pixelInImageA,
                MATCH_CIRCLE_RADIUS_PIXELS,
                MATCH_LINE_COLOUR_GREEN,
                LINE_THICKNESS_PIXELS,
                Imgproc.LINE_AA
            )
            Imgproc.circle(
                sideBySideImage,
                pixelInImageBOnCanvas,
                MATCH_CIRCLE_RADIUS_PIXELS,
                MATCH_LINE_COLOUR_GREEN,
                LINE_THICKNESS_PIXELS,
                Imgproc.LINE_AA
            )
        }

        Imgproc.putText(
            sideBySideImage,
            "keyframe ${keyframeA.id} - keyframe ${keyframeB.id}: $matchCount matches",
            Point(12.0, 32.0),
            Imgproc.FONT_HERSHEY_SIMPLEX,
            0.9,
            CAPTION_COLOUR_WHITE,
            2,
        )
        return sideBySideImage
    }

    private fun convertKeyframeToBgrMatPaddedToHeight(keyframe: Keyframe, targetHeight: Int): Mat {
        val imageInRgbOrder = convertRgbPlaneToOpenCvMat(keyframe)
        val imageInBgrOrder = Mat()
        Imgproc.cvtColor(imageInRgbOrder, imageInBgrOrder, Imgproc.COLOR_RGB2BGR)
        imageInRgbOrder.release()
        if (imageInBgrOrder.rows() == targetHeight) return imageInBgrOrder

        val paddedImage = Mat()
        val missingRowsAtBottom = targetHeight - imageInBgrOrder.rows()
        Core.copyMakeBorder(
            imageInBgrOrder, paddedImage, 0, missingRowsAtBottom, 0, 0, Core.BORDER_CONSTANT, PADDING_COLOUR_BLACK
        )
        imageInBgrOrder.release()
        return paddedImage
    }
}
