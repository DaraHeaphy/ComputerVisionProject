package com.scantoar.sfm.frontend

import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.IOException

/**
 * Turns ordinary photos into keyframes, for testing the front end before a recorded fixture
 * exists. Photos carry no intrinsics or AR pose, so the focal length is a guess and the pose
 * is the identity; the front end never reads the pose.
 */
object PhotoKeyframeLoader {
    private val SUPPORTED_PHOTO_EXTENSIONS = setOf("jpg", "jpeg", "png")
    private const val ONE_SECOND_IN_NANOSECONDS = 1_000_000_000L
    private const val DIGITS_TO_PAD_NUMBERS_TO = 20

    fun loadPhotosAsKeyframesSortedByFileName(
        photoDirectory: File,
        maximumLongerSidePixels: Int = 1280,
        focalLengthAsFractionOfLongerSide: Float = 0.75f, // close to a phone main camera
    ): List<Keyframe> {
        require(maximumLongerSidePixels > 0) { "maximumLongerSidePixels must be positive" }
        require(focalLengthAsFractionOfLongerSide > 0f && focalLengthAsFractionOfLongerSide.isFinite()) {
            "focalLengthAsFractionOfLongerSide must be positive and finite"
        }
        val photoFilesSortedByName =
            photoDirectory.listFiles { file -> file.isFile && file.extension.lowercase() in SUPPORTED_PHOTO_EXTENSIONS }
                ?.sortedBy { file -> padNumbersSoTheySortByValue(file.name) }
                ?: throw IOException("Cannot list $photoDirectory")
        if (photoFilesSortedByName.isEmpty()) throw IOException("No photos in $photoDirectory")

        return photoFilesSortedByName.mapIndexed { keyframeId, photoFile ->
            loadPhotoAsKeyframe(photoFile, keyframeId, maximumLongerSidePixels, focalLengthAsFractionOfLongerSide)
        }
    }

    private fun loadPhotoAsKeyframe(
        photoFile: File,
        keyframeId: Int,
        maximumLongerSidePixels: Int,
        focalLengthAsFractionOfLongerSide: Float,
    ): Keyframe {
        val grayAndRgbPlanes = useMatsThenRelease {
            val photoInBgrOrder = releaseLater(Imgcodecs.imread(photoFile.absolutePath, Imgcodecs.IMREAD_COLOR))
            if (photoInBgrOrder.empty()) throw IOException("Cannot decode ${photoFile.name}")
            val resizedPhotoInBgrOrder =
                releaseLater(shrinkSoLongerSideIsAtMost(photoInBgrOrder, maximumLongerSidePixels))
            convertBgrMatToGrayAndRgbPlanes(resizedPhotoInBgrOrder)
        }
        return Keyframe(
            id = keyframeId,
            timestampNs = keyframeId * ONE_SECOND_IN_NANOSECONDS,
            gray = grayAndRgbPlanes.grayPlaneBytes,
            rgb = grayAndRgbPlanes.rgbPlaneBytes,
            intrinsics = guessIntrinsicsWithCentredPrincipalPoint(grayAndRgbPlanes, focalLengthAsFractionOfLongerSide),
            arWorldFromCamera = createIdentityPoseColumnMajor(),
        )
    }

    private fun guessIntrinsicsWithCentredPrincipalPoint(
        grayAndRgbPlanes: GrayAndRgbPlanes,
        focalLengthAsFractionOfLongerSide: Float,
    ): Intrinsics {
        val imageWidth = grayAndRgbPlanes.imageWidth
        val imageHeight = grayAndRgbPlanes.imageHeight
        val guessedFocalLengthPixels = focalLengthAsFractionOfLongerSide * maxOf(imageWidth, imageHeight)
        return Intrinsics(
            fx = guessedFocalLengthPixels,
            fy = guessedFocalLengthPixels,
            cx = imageWidth / 2f,
            cy = imageHeight / 2f,
            width = imageWidth,
            height = imageHeight,
        )
    }

    private fun padNumbersSoTheySortByValue(fileName: String): String =
        fileName.replace(Regex("\\d+")) { digitRun -> digitRun.value.padStart(DIGITS_TO_PAD_NUMBERS_TO, '0') }

    private fun shrinkSoLongerSideIsAtMost(image: Mat, maximumLongerSidePixels: Int): Mat {
        val scaleFactor = maximumLongerSidePixels.toDouble() / maxOf(image.cols(), image.rows())
        if (scaleFactor >= 1.0) return image
        val shrunkImage = Mat()
        Imgproc.resize(image, shrunkImage, Size(), scaleFactor, scaleFactor, Imgproc.INTER_AREA)
        return shrunkImage
    }
}
