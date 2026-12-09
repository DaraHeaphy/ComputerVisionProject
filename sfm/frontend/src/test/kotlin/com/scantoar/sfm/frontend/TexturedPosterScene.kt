package com.scantoar.sfm.frontend

import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.cos
import kotlin.math.sin

/**
 * A flat textured poster in front of a camera that slides right and turns a little between shots.
 * Because the poster is flat, each view is the texture warped by a known 3x3 homography,
 * so the true position of every texture point in every image is known.
 */
class TexturedPosterScene(
    val cameraIntrinsics: Intrinsics = DEFAULT_TEST_INTRINSICS,
    private val posterTexturePixels: Int = 1024,
    private val posterHalfWidthMetres: Double = 1.0,
    private val posterDistanceMetres: Double = 1.5,
) {
    private val posterTexture: Mat =
        SyntheticTestImages.createRandomShapesTextureInBgrOrder(posterTexturePixels, posterTexturePixels)

    /** Row-major 3x3: homography[row][column]. */
    fun posterPixelToImagePixelHomography(
        cameraPositionRightMetres: Double, cameraYawRadians: Double
    ): Array<DoubleArray> {
        val cosineOfYaw = cos(cameraYawRadians)
        val sineOfYaw = sin(cameraYawRadians)
        val worldToCameraRotation = arrayOf(
            doubleArrayOf(cosineOfYaw, 0.0, sineOfYaw),
            doubleArrayOf(0.0, 1.0, 0.0),
            doubleArrayOf(-sineOfYaw, 0.0, cosineOfYaw),
        )
        val worldToCameraTranslation =
            DoubleArray(3) { row -> -worldToCameraRotation[row][0] * cameraPositionRightMetres }

        // Every poster point has Z = posterDistance, so R*(X, Y, Z) + t = X*r1 + Y*r2 + (Z*r3 + t):
        // a 3x3 matrix [r1 r2 Z*r3+t] maps (X, Y, 1) on the poster into camera coordinates.
        val posterMetresToCameraCoordinates = Array(3) { row ->
            doubleArrayOf(
                worldToCameraRotation[row][0],
                worldToCameraRotation[row][1],
                worldToCameraRotation[row][2] * posterDistanceMetres + worldToCameraTranslation[row],
            )
        }
        val cameraMatrixK = arrayOf(
            doubleArrayOf(cameraIntrinsics.fx.toDouble(), 0.0, cameraIntrinsics.cx.toDouble()),
            doubleArrayOf(0.0, cameraIntrinsics.fy.toDouble(), cameraIntrinsics.cy.toDouble()),
            doubleArrayOf(0.0, 0.0, 1.0),
        )
        val metresPerPosterPixel = 2 * posterHalfWidthMetres / posterTexturePixels
        val posterPixelToPosterMetres = arrayOf(
            doubleArrayOf(metresPerPosterPixel, 0.0, -posterHalfWidthMetres),
            doubleArrayOf(0.0, metresPerPosterPixel, -posterHalfWidthMetres),
            doubleArrayOf(0.0, 0.0, 1.0),
        )
        return multiply3x3(multiply3x3(cameraMatrixK, posterMetresToCameraCoordinates), posterPixelToPosterMetres)
    }

    fun renderKeyframe(posterPixelToImagePixel: Array<DoubleArray>, keyframeId: Int): Keyframe {
        val homographyMat = convert3x3ToMat(posterPixelToImagePixel)
        val renderedImageInBgrOrder = Mat()
        val imageSize = Size(cameraIntrinsics.width.toDouble(), cameraIntrinsics.height.toDouble())
        Imgproc.warpPerspective(posterTexture, renderedImageInBgrOrder, homographyMat, imageSize)
        val keyframe = SyntheticTestImages.convertBgrImageToKeyframe(renderedImageInBgrOrder, keyframeId)
        homographyMat.release()
        renderedImageInBgrOrder.release()
        return keyframe
    }

    fun releaseNativeTextureMemory() = posterTexture.release()

    companion object {
        val DEFAULT_TEST_INTRINSICS = Intrinsics(800f, 800f, 480f, 360f, 960, 720)

        fun multiply3x3(left: Array<DoubleArray>, right: Array<DoubleArray>): Array<DoubleArray> =
            Array(3) { row -> DoubleArray(3) { column -> (0 until 3).sumOf { k -> left[row][k] * right[k][column] } } }

        fun invert3x3(matrix: Array<DoubleArray>): Array<DoubleArray> {
            val matrixMat = convert3x3ToMat(matrix)
            val inverseMat = matrixMat.inv()
            val inverseValuesRowMajor = DoubleArray(9)
            inverseMat.get(0, 0, inverseValuesRowMajor)
            matrixMat.release()
            inverseMat.release()
            return Array(3) { row -> DoubleArray(3) { column -> inverseValuesRowMajor[row * 3 + column] } }
        }

        /** Multiplies (column, row, 1) by the homography, then divides by the third coordinate. */
        fun applyHomographyToPixel(homography: Array<DoubleArray>, pixelColumn: Double, pixelRow: Double): Point {
            val homogeneousScale = homography[2][0] * pixelColumn + homography[2][1] * pixelRow + homography[2][2]
            return Point(
                (homography[0][0] * pixelColumn + homography[0][1] * pixelRow + homography[0][2]) / homogeneousScale,
                (homography[1][0] * pixelColumn + homography[1][1] * pixelRow + homography[1][2]) / homogeneousScale,
            )
        }

        private fun convert3x3ToMat(matrix: Array<DoubleArray>): Mat {
            val matrixMat = Mat(3, 3, CvType.CV_64F)
            for (row in 0 until 3) matrixMat.put(row, 0, *matrix[row])
            return matrixMat
        }
    }
}
