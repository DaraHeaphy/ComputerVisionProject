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
    const val DEFAULT_DRAW_EVERY_NTH_MATCH = 4

    // OpenCV colours are in blue, green, red order.
    private val MATCH_LINE_COLOUR_GREEN = Scalar(0.0, 255.0, 0.0)
    private val CAPTION_COLOUR_WHITE = Scalar(255.0, 255.0, 255.0)
    private val PADDING_COLOUR_BLACK = Scalar(0.0, 0.0, 0.0)
    private const val MATCH_CIRCLE_RADIUS_PIXELS = 3
    private const val LINE_THICKNESS_PIXELS = 1
    private const val CAPTION_FONT_SCALE = 0.9
    private const val CAPTION_THICKNESS_PIXELS = 2
    private val CAPTION_TOP_LEFT_CORNER = Point(12.0, 32.0)

    internal fun saveKeypointMatchesSideBySide(
        keyframeA: Keyframe,
        keypointsInImageA: DetectedKeypoints,
        keyframeB: Keyframe,
        keypointsInImageB: DetectedKeypoints,
        keypointMatches: List<KeypointMatch>,
        outputImagePath: String,
        drawEveryNthMatch: Int = DEFAULT_DRAW_EVERY_NTH_MATCH,
    ): Boolean {
        val matchedPixelCoordinatesInA = FloatArray(keypointMatches.size * 2)
        val matchedPixelCoordinatesInB = FloatArray(keypointMatches.size * 2)
        for ((matchIndex, match) in keypointMatches.withIndex()) {
            val keypointIndexInA = match.keypointIndexInImageA
            val keypointIndexInB = match.keypointIndexInImageB
            matchedPixelCoordinatesInA[2 * matchIndex] = keypointsInImageA.pixelColumnOfKeypoint(keypointIndexInA)
            matchedPixelCoordinatesInA[2 * matchIndex + 1] = keypointsInImageA.pixelRowOfKeypoint(keypointIndexInA)
            matchedPixelCoordinatesInB[2 * matchIndex] = keypointsInImageB.pixelColumnOfKeypoint(keypointIndexInB)
            matchedPixelCoordinatesInB[2 * matchIndex + 1] = keypointsInImageB.pixelRowOfKeypoint(keypointIndexInB)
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
        drawEveryNthMatch: Int = DEFAULT_DRAW_EVERY_NTH_MATCH,
    ): Boolean = useMatsThenRelease {
        val sideBySideImage = releaseLater(
            drawMatchedPixelsSideBySide(
                keyframeA, matchedPixelCoordinatesInA, keyframeB, matchedPixelCoordinatesInB, drawEveryNthMatch,
            ),
        )
        Imgcodecs.imwrite(outputImagePath, sideBySideImage)
    }

    /** The caller owns the returned image and must release it. */
    fun drawMatchedPixelsSideBySide(
        keyframeA: Keyframe,
        matchedPixelCoordinatesInA: FloatArray,
        keyframeB: Keyframe,
        matchedPixelCoordinatesInB: FloatArray,
        drawEveryNthMatch: Int = DEFAULT_DRAW_EVERY_NTH_MATCH,
    ): Mat {
        require(matchedPixelCoordinatesInA.size == matchedPixelCoordinatesInB.size) {
            "Both images need one pixel per match"
        }
        require(drawEveryNthMatch >= 1) { "drawEveryNthMatch must be at least 1" }

        val sideBySideImage = placeKeyframesSideBySide(keyframeA, keyframeB)
        try {
            drawMatchLinesAndCaption(
                sideBySideImage, keyframeA, matchedPixelCoordinatesInA, keyframeB, matchedPixelCoordinatesInB,
                drawEveryNthMatch,
            )
        } catch (drawingFailure: RuntimeException) {
            sideBySideImage.release()
            throw drawingFailure
        }
        return sideBySideImage
    }

    private fun drawMatchLinesAndCaption(
        sideBySideImage: Mat,
        keyframeA: Keyframe,
        matchedPixelCoordinatesInA: FloatArray,
        keyframeB: Keyframe,
        matchedPixelCoordinatesInB: FloatArray,
        drawEveryNthMatch: Int,
    ) {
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
            drawMatchLineWithEndCircles(sideBySideImage, pixelInImageA, pixelInImageBOnCanvas)
        }
        Imgproc.putText(
            sideBySideImage,
            "keyframe ${keyframeA.id} - keyframe ${keyframeB.id}: $matchCount matches",
            CAPTION_TOP_LEFT_CORNER,
            Imgproc.FONT_HERSHEY_SIMPLEX,
            CAPTION_FONT_SCALE,
            CAPTION_COLOUR_WHITE,
            CAPTION_THICKNESS_PIXELS,
        )
    }

    private fun placeKeyframesSideBySide(keyframeA: Keyframe, keyframeB: Keyframe): Mat = useMatsThenRelease {
        val commonHeight = maxOf(keyframeA.intrinsics.height, keyframeB.intrinsics.height)
        val imageAInBgrOrder = releaseLater(convertKeyframeToBgrMatPaddedToHeight(keyframeA, commonHeight))
        val imageBInBgrOrder = releaseLater(convertKeyframeToBgrMatPaddedToHeight(keyframeB, commonHeight))
        val sideBySideImage = Mat()
        Core.hconcat(listOf(imageAInBgrOrder, imageBInBgrOrder), sideBySideImage)
        sideBySideImage
    }

    private fun drawMatchLineWithEndCircles(image: Mat, pixelInImageA: Point, pixelInImageBOnCanvas: Point) {
        val lineColour = MATCH_LINE_COLOUR_GREEN
        Imgproc.line(image, pixelInImageA, pixelInImageBOnCanvas, lineColour, LINE_THICKNESS_PIXELS, Imgproc.LINE_AA)
        for (matchEnd in listOf(pixelInImageA, pixelInImageBOnCanvas)) {
            Imgproc.circle(
                image, matchEnd, MATCH_CIRCLE_RADIUS_PIXELS, lineColour, LINE_THICKNESS_PIXELS, Imgproc.LINE_AA,
            )
        }
    }

    private fun convertKeyframeToBgrMatPaddedToHeight(keyframe: Keyframe, targetHeight: Int): Mat = useMatsThenRelease {
        val imageInRgbOrder = releaseLater(convertRgbPlaneToOpenCvMat(keyframe))
        val imageInBgrOrder = Mat()
        Imgproc.cvtColor(imageInRgbOrder, imageInBgrOrder, Imgproc.COLOR_RGB2BGR)
        if (imageInBgrOrder.rows() == targetHeight) return@useMatsThenRelease imageInBgrOrder

        releaseLater(imageInBgrOrder)
        val paddedImage = Mat()
        val missingRowsAtBottom = targetHeight - imageInBgrOrder.rows()
        Core.copyMakeBorder(
            imageInBgrOrder, paddedImage, 0, missingRowsAtBottom, 0, 0, Core.BORDER_CONSTANT, PADDING_COLOUR_BLACK,
        )
        paddedImage
    }
}
