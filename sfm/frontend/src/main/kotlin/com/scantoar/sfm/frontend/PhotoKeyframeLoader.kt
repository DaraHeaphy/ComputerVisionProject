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
    private val IDENTITY_POSE_COLUMN_MAJOR = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )
    private const val ONE_SECOND_IN_NANOSECONDS = 1_000_000_000L

    fun loadPhotosAsKeyframesSortedByFileName(
        photoDirectory: File,
        maximumLongerSidePixels: Int = 1280,
        focalLengthAsFractionOfLongerSide: Float = 0.75f, // close to a phone main camera
    ): List<Keyframe> {
        val photoFilesSortedByName =
            photoDirectory.listFiles { file -> file.extension.lowercase() in SUPPORTED_PHOTO_EXTENSIONS }
                ?.sortedBy { file -> file.name } ?: throw IOException("Cannot list $photoDirectory")
        if (photoFilesSortedByName.isEmpty()) throw IOException("No photos in $photoDirectory")

        val keyframes = ArrayList<Keyframe>()
        for ((keyframeId, photoFile) in photoFilesSortedByName.withIndex()) {
            keyframes += loadPhotoAsKeyframe(
                photoFile, keyframeId, maximumLongerSidePixels, focalLengthAsFractionOfLongerSide
            )
        }
        return keyframes
    }

    private fun loadPhotoAsKeyframe(
        photoFile: File,
        keyframeId: Int,
        maximumLongerSidePixels: Int,
        focalLengthAsFractionOfLongerSide: Float,
    ): Keyframe {
        val photoInBgrOrder = Imgcodecs.imread(photoFile.absolutePath, Imgcodecs.IMREAD_COLOR)
        if (photoInBgrOrder.empty()) throw IOException("Cannot decode ${photoFile.name}")
        val resizedPhotoInBgrOrder = shrinkSoLongerSideIsAtMost(photoInBgrOrder, maximumLongerSidePixels)
        val imageWidth = resizedPhotoInBgrOrder.cols()
        val imageHeight = resizedPhotoInBgrOrder.rows()

        val photoInRgbOrder = Mat()
        Imgproc.cvtColor(resizedPhotoInBgrOrder, photoInRgbOrder, Imgproc.COLOR_BGR2RGB)
        val grayPhoto = Mat()
        Imgproc.cvtColor(resizedPhotoInBgrOrder, grayPhoto, Imgproc.COLOR_BGR2GRAY)

        val rgbPlaneBytes = ByteArray(imageWidth * imageHeight * 3)
        photoInRgbOrder.get(0, 0, rgbPlaneBytes)
        val grayPlaneBytes = ByteArray(imageWidth * imageHeight)
        grayPhoto.get(0, 0, grayPlaneBytes)
        listOf(photoInBgrOrder, resizedPhotoInBgrOrder, photoInRgbOrder, grayPhoto).distinct().forEach { it.release() }

        val guessedFocalLengthPixels = focalLengthAsFractionOfLongerSide * maxOf(imageWidth, imageHeight)
        return Keyframe(
            id = keyframeId,
            timestampNs = keyframeId * ONE_SECOND_IN_NANOSECONDS,
            gray = grayPlaneBytes,
            rgb = rgbPlaneBytes,
            intrinsics = Intrinsics(
                fx = guessedFocalLengthPixels,
                fy = guessedFocalLengthPixels,
                cx = imageWidth / 2f,
                cy = imageHeight / 2f,
                width = imageWidth,
                height = imageHeight,
            ),
            arWorldFromCamera = IDENTITY_POSE_COLUMN_MAJOR.copyOf(),
        )
    }

    private fun shrinkSoLongerSideIsAtMost(image: Mat, maximumLongerSidePixels: Int): Mat {
        val scaleFactor = maximumLongerSidePixels.toDouble() / maxOf(image.cols(), image.rows())
        if (scaleFactor >= 1.0) return image
        val shrunkImage = Mat()
        Imgproc.resize(image, shrunkImage, Size(), scaleFactor, scaleFactor, Imgproc.INTER_AREA)
        return shrunkImage
    }
}
