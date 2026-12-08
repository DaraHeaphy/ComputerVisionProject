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
        val grayAndRgbPlanes = convertBgrMatToGrayAndRgbPlanes(imageInBgrOrder)
        val imageWidth = grayAndRgbPlanes.imageWidth
        val imageHeight = grayAndRgbPlanes.imageHeight
        return Keyframe(
            id = keyframeId,
            timestampNs = keyframeId.toLong(),
            gray = grayAndRgbPlanes.grayPlaneBytes,
            rgb = grayAndRgbPlanes.rgbPlaneBytes,
            intrinsics = Intrinsics(800f, 800f, imageWidth / 2f, imageHeight / 2f, imageWidth, imageHeight),
            arWorldFromCamera = createIdentityPoseColumnMajor(),
        )
    }
}
