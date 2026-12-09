package com.scantoar.sfm.frontend

import org.opencv.imgcodecs.Imgcodecs
import java.io.IOException
import java.nio.file.Files
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PhotoKeyframeLoaderTest {
    @BeforeTest
    fun loadOpenCvNativeLibrary() = nu.pattern.OpenCV.loadLocally()

    @Test
    fun photosLoadInNumericFileNameOrderShrunkToMaximumSizeWithGuessedIntrinsics() {
        val photoDirectory = Files.createTempDirectory("photos").toFile()
        val largeLandscapePhoto = SyntheticTestImages.createRandomShapesTextureInBgrOrder(2560, 1440)
        val smallPortraitPhoto = SyntheticTestImages.createRandomShapesTextureInBgrOrder(480, 640)
        Imgcodecs.imwrite(photoDirectory.resolve("photo10_second.png").path, largeLandscapePhoto)
        Imgcodecs.imwrite(photoDirectory.resolve("photo2_first.png").path, smallPortraitPhoto)
        photoDirectory.resolve("notes.txt").writeText("not a photo")

        val loadedKeyframes = PhotoKeyframeLoader.loadPhotosAsKeyframesSortedByFileName(
            photoDirectory, maximumLongerSidePixels = 1280, focalLengthAsFractionOfLongerSide = 0.75f,
        )

        assertEquals(listOf(0, 1), loadedKeyframes.map { keyframe -> keyframe.id })
        val firstKeyframeIntrinsics = loadedKeyframes[0].intrinsics
        assertEquals(480 to 640, firstKeyframeIntrinsics.width to firstKeyframeIntrinsics.height)
        assertEquals(0.75f * 640, firstKeyframeIntrinsics.fx)

        val secondKeyframeIntrinsics = loadedKeyframes[1].intrinsics
        assertEquals(1280 to 720, secondKeyframeIntrinsics.width to secondKeyframeIntrinsics.height)
        assertEquals(0.75f * 1280, secondKeyframeIntrinsics.fx)
        assertEquals(640f to 360f, secondKeyframeIntrinsics.cx to secondKeyframeIntrinsics.cy)
        assertEquals(1280 * 720, loadedKeyframes[1].gray.size)
        assertEquals(1280 * 720 * 3, loadedKeyframes[1].rgb.size)

        largeLandscapePhoto.release()
        smallPortraitPhoto.release()
        photoDirectory.deleteRecursively()
    }

    @Test
    fun photoThatCannotBeDecodedFailsWithAnIoError() {
        val photoDirectory = Files.createTempDirectory("photos").toFile()
        photoDirectory.resolve("broken.jpg").writeText("not really a jpeg")
        try {
            assertFailsWith<IOException> { PhotoKeyframeLoader.loadPhotosAsKeyframesSortedByFileName(photoDirectory) }
        } finally {
            photoDirectory.deleteRecursively()
        }
    }
}
