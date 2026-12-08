package com.scantoar.sfm.frontend

import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.util.Random

object SyntheticTestImages {
    private val IDENTITY_POSE_COLUMN_MAJOR =
        floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)

    fun createRandomShapesTextureInBgrOrder(textureWidth: Int, textureHeight: Int, randomSeed: Long = 42): Mat {
        val greyBackground = Scalar(128.0, 128.0, 128.0)
        val texture = Mat(textureHeight, textureWidth, CvType.CV_8UC3, greyBackground)
        val seededRandom = Random(randomSeed)
        val fillShape = -1
        repeat(1500) {
            val shapeCorner =
                Point(seededRandom.nextInt(textureWidth).toDouble(), seededRandom.nextInt(textureHeight).toDouble())
            val shapeColour = Scalar(
                seededRandom.nextInt(256).toDouble(),
                seededRandom.nextInt(256).toDouble(),
                seededRandom.nextInt(256).toDouble(),
            )
            if (seededRandom.nextBoolean()) {
                Imgproc.circle(texture, shapeCorner, 4 + seededRandom.nextInt(20), shapeColour, fillShape)
            } else {
                val oppositeCorner =
                    Point(shapeCorner.x + 5 + seededRandom.nextInt(30), shapeCorner.y + 5 + seededRandom.nextInt(30))
                Imgproc.rectangle(texture, shapeCorner, oppositeCorner, shapeColour, fillShape)
            }
        }
        Imgproc.GaussianBlur(texture, texture, Size(3.0, 3.0), 0.0)
        return texture
    }

    fun convertBgrImageToKeyframe(imageInBgrOrder: Mat, keyframeId: Int): Keyframe {
        val imageWidth = imageInBgrOrder.cols()
        val imageHeight = imageInBgrOrder.rows()
        val imageInRgbOrder = Mat()
        Imgproc.cvtColor(imageInBgrOrder, imageInRgbOrder, Imgproc.COLOR_BGR2RGB)
        val grayImage = Mat()
        Imgproc.cvtColor(imageInBgrOrder, grayImage, Imgproc.COLOR_BGR2GRAY)
        val rgbPlaneBytes = ByteArray(imageWidth * imageHeight * 3)
        imageInRgbOrder.get(0, 0, rgbPlaneBytes)
        val grayPlaneBytes = ByteArray(imageWidth * imageHeight)
        grayImage.get(0, 0, grayPlaneBytes)
        imageInRgbOrder.release()
        grayImage.release()
        return Keyframe(
            id = keyframeId,
            timestampNs = keyframeId.toLong(),
            gray = grayPlaneBytes,
            rgb = rgbPlaneBytes,
            intrinsics = Intrinsics(800f, 800f, imageWidth / 2f, imageHeight / 2f, imageWidth, imageHeight),
            arWorldFromCamera = IDENTITY_POSE_COLUMN_MAJOR.copyOf(),
        )
    }

    fun shiftImageByPixels(image: Mat, shiftRightPixels: Double, shiftDownPixels: Double): Mat {
        val translationMatrix = Mat(2, 3, CvType.CV_64F)
        translationMatrix.put(0, 0, 1.0, 0.0, shiftRightPixels, 0.0, 1.0, shiftDownPixels)
        val shiftedImage = Mat()
        Imgproc.warpAffine(image, shiftedImage, translationMatrix, image.size())
        translationMatrix.release()
        return shiftedImage
    }
}
