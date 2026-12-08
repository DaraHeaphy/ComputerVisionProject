package com.scantoar.sfm.frontend

import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * End-to-end check of the front end on FAKE images where we know the right answer.
 *
 * THE SET-UP
 * A flat, randomly textured poster hangs 1.5 m in front of the camera. The camera
 * takes 4 pictures, sliding 8 cm to the right and turning 0.03 rad (about 1.7°)
 * each time. Because the scene is a flat plane, the mapping from poster pixels to
 * image pixels is a single 3x3 matrix called a HOMOGRAPHY, and OpenCV's
 * warpPerspective can draw each picture with it.
 *
 * THE CHECK
 * Since we built the homographies, we know exactly where any pixel of image A
 * must land in image B. Every match the front end returns is compared against
 * that truth; at least 97% must be within 3 pixels.
 *
 * Homographies are written as 3x3 row-major Array<DoubleArray>, i.e. h[row][col].
 */
class OpenCvFrontEndTest {
    private val width = 960
    private val height = 720
    private val camera = Intrinsics(fx = 800f, fy = 800f, cx = width / 2f, cy = height / 2f, width = width, height = height)

    private val textureSize = 1024        // the poster image is 1024 x 1024 pixels
    private val posterHalfWidth = 1.0     // metres: the poster covers x and y from -1 to +1
    private val posterDistance = 1.5      // metres in front of the first camera

    @BeforeTest
    fun loadOpenCv() = nu.pattern.OpenCV.loadLocally() // loads the native OpenCV library on a laptop

    @Test
    fun verifiedMatchesAgreeWithTrueGeometry() {
        val texture = makeTexture()
        val homographies = (0 until 4).map { i -> posterToImage(cameraX = 0.08 * i, yawRad = -0.03 * i) }
        // Keyframe ids start at 10 (not 0) to catch code that mixes up ids and list positions.
        val keyframes = homographies.mapIndexed { i, h -> render(texture, h, id = 10 + i) }

        val result = OpenCvFrontEnd().matchDetailed(keyframes)
        result.stats.forEach { println(it) }
        println("tracks: ${result.trackCount}")

        // 1. Neighbouring pictures overlap a lot, so their pairs must be accepted.
        for (i in 0 until 3) {
            val s = result.stats.first { it.keyframeA == 10 + i && it.keyframeB == 11 + i }
            assertTrue(s.accepted && s.inliers >= 100, "pair $s should be accepted")
        }

        // 2. Each returned match must agree with the true geometry.
        //    Image A pixel -> poster pixel (inverse of A's homography) -> image B pixel (B's homography).
        var correct = 0
        var total = 0
        for (pair in result.pairs) {
            val aToB = multiply(homographies[pair.keyframeB - 10], invert(homographies[pair.keyframeA - 10]))
            for (k in pair.trackIds.indices) {
                val predicted = applyHomography(aToB, pair.pixelsA[2 * k].toDouble(), pair.pixelsA[2 * k + 1].toDouble())
                val errorPx = hypot(predicted.x - pair.pixelsB[2 * k], predicted.y - pair.pixelsB[2 * k + 1])
                if (errorPx < 3.0) correct++
                total++
            }
        }
        println("geometrically correct: $correct / $total")
        assertTrue(total > 0 && correct >= 0.97 * total, "only $correct of $total correspondences are correct")

        // 3. A track is one 3D point, so in any one keyframe it must always be the SAME pixel,
        //    whichever pair we look at. Otherwise the track "forks".
        val pixelOf = HashMap<Pair<Int, Int>, Pair<Float, Float>>() // (trackId, keyframeId) -> (u, v)
        for (pair in result.pairs) {
            for (k in pair.trackIds.indices) {
                val trackId = pair.trackIds[k]
                checkSamePixel(pixelOf, trackId, pair.keyframeA, pair.pixelsA[2 * k], pair.pixelsA[2 * k + 1])
                checkSamePixel(pixelOf, trackId, pair.keyframeB, pair.pixelsB[2 * k], pair.pixelsB[2 * k + 1])
            }
        }

        // Save a picture of the matches so a human can look at it (sfm/frontend/build/match-test.png).
        File("build").mkdirs()
        MatchVisualizer.save(keyframes[0], keyframes[1], result.pairs.first(), "build/match-test.png")
    }

    private fun checkSamePixel(
        pixelOf: HashMap<Pair<Int, Int>, Pair<Float, Float>>,
        trackId: Int, keyframeId: Int, u: Float, v: Float,
    ) {
        val previous = pixelOf.putIfAbsent(trackId to keyframeId, u to v)
        assertTrue(previous == null || previous == (u to v), "track $trackId forks in keyframe $keyframeId")
    }

    /** Random coloured circles and squares on grey: lots of corners for ORB to find. */
    private fun makeTexture(): Mat {
        val texture = Mat(textureSize, textureSize, CvType.CV_8UC3, Scalar(128.0, 128.0, 128.0))
        val random = java.util.Random(42) // fixed seed, so every run draws the same texture
        repeat(1500) {
            val corner = Point(random.nextInt(textureSize).toDouble(), random.nextInt(textureSize).toDouble())
            val colour = Scalar(random.nextInt(256).toDouble(), random.nextInt(256).toDouble(), random.nextInt(256).toDouble())
            val filled = -1 // thickness -1 means "fill the shape"
            if (random.nextBoolean()) {
                Imgproc.circle(texture, corner, 4 + random.nextInt(20), colour, filled)
            } else {
                val opposite = Point(corner.x + 5 + random.nextInt(30), corner.y + 5 + random.nextInt(30))
                Imgproc.rectangle(texture, corner, opposite, colour, filled)
            }
        }
        // A slight blur stops edges being perfectly sharp, like a real camera.
        Imgproc.GaussianBlur(texture, texture, Size(3.0, 3.0), 0.0)
        return texture
    }

    /**
     * Builds the homography that maps a poster pixel to an image pixel, for a camera
     * standing at (cameraX, 0, 0) and turned left/right by [yawRad].
     *
     * It is the product of three steps, applied right to left:
     *
     *   H = K * [r1 r2 t'] * S
     *
     *  S         poster pixel (px, py) -> point (X, Y) on the poster, in metres.
     *  [r1 r2 t'] point (X, Y, posterDistance) in the world -> point in camera coordinates.
     *            A world point p goes to R*p + t. Because every poster point has the same
     *            Z = posterDistance, R*p + t = X*r1 + Y*r2 + (posterDistance*r3 + t), where
     *            r1, r2, r3 are the columns of R. So the 3x3 matrix [r1 r2 t'] with
     *            t' = posterDistance*r3 + t does the whole job on (X, Y, 1).
     *  K         camera coordinates -> pixels (the usual intrinsics matrix).
     *
     * R rotates about the vertical (Y) axis by yawRad. t = -R*c, where c is the camera
     * centre; this is the standard world-to-camera convention.
     */
    private fun posterToImage(cameraX: Double, yawRad: Double): Array<DoubleArray> {
        val c = cos(yawRad)
        val s = sin(yawRad)
        val r = arrayOf(
            doubleArrayOf(c, 0.0, s),
            doubleArrayOf(0.0, 1.0, 0.0),
            doubleArrayOf(-s, 0.0, c),
        )
        // t = -R * (cameraX, 0, 0): only R's first column matters because the centre has y = z = 0.
        val t = DoubleArray(3) { row -> -r[row][0] * cameraX }

        val planeToCamera = Array(3) { row ->
            doubleArrayOf(r[row][0], r[row][1], r[row][2] * posterDistance + t[row])
        }
        val k = arrayOf(
            doubleArrayOf(camera.fx.toDouble(), 0.0, camera.cx.toDouble()),
            doubleArrayOf(0.0, camera.fy.toDouble(), camera.cy.toDouble()),
            doubleArrayOf(0.0, 0.0, 1.0),
        )
        val metresPerPixel = 2 * posterHalfWidth / textureSize
        val posterPixelToMetres = arrayOf(
            doubleArrayOf(metresPerPixel, 0.0, -posterHalfWidth), // X = px * metresPerPixel - halfWidth
            doubleArrayOf(0.0, metresPerPixel, -posterHalfWidth),
            doubleArrayOf(0.0, 0.0, 1.0),
        )
        return multiply(multiply(k, planeToCamera), posterPixelToMetres)
    }

    /** Draws the poster as camera [id] would see it, and packs it into a Keyframe. */
    private fun render(texture: Mat, homography: Array<DoubleArray>, id: Int): Keyframe {
        val bgr = Mat()
        val hMat = toMat(homography)
        Imgproc.warpPerspective(texture, bgr, hMat, Size(width.toDouble(), height.toDouble()))
        val rgb = Mat()
        Imgproc.cvtColor(bgr, rgb, Imgproc.COLOR_BGR2RGB)
        val gray = Mat()
        Imgproc.cvtColor(bgr, gray, Imgproc.COLOR_BGR2GRAY)

        val grayBytes = ByteArray(width * height)
        gray.get(0, 0, grayBytes)
        val rgbBytes = ByteArray(width * height * 3)
        rgb.get(0, 0, rgbBytes)
        listOf(bgr, hMat, rgb, gray).forEach { it.release() }

        val identityPose = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        return Keyframe(
            id = id,
            timestampNs = id * 1_000_000L,
            gray = grayBytes,
            rgb = rgbBytes,
            intrinsics = camera,
            arWorldFromCamera = identityPose, // the front end does not use poses
        )
    }

    // ---------- tiny 3x3 matrix helpers ----------

    private fun multiply(a: Array<DoubleArray>, b: Array<DoubleArray>): Array<DoubleArray> =
        Array(3) { row -> DoubleArray(3) { col -> (0 until 3).sumOf { i -> a[row][i] * b[i][col] } } }

    private fun invert(m: Array<DoubleArray>): Array<DoubleArray> {
        val mat = toMat(m)
        val inverse = mat.inv()
        val values = DoubleArray(9)
        inverse.get(0, 0, values)
        mat.release()
        inverse.release()
        return Array(3) { row -> DoubleArray(3) { col -> values[row * 3 + col] } }
    }

    private fun toMat(m: Array<DoubleArray>): Mat {
        val mat = Mat(3, 3, CvType.CV_64F) // 3x3 of 64-bit doubles
        for (row in 0 until 3) mat.put(row, 0, *m[row])
        return mat
    }

    /**
     * Applies a homography to pixel (x, y). Homographies work in "homogeneous"
     * coordinates: multiply (x, y, 1) by H to get (x', y', z'), then divide by z'
     * to get back to a normal pixel.
     */
    private fun applyHomography(h: Array<DoubleArray>, x: Double, y: Double): Point {
        val z = h[2][0] * x + h[2][1] * y + h[2][2]
        return Point(
            (h[0][0] * x + h[0][1] * y + h[0][2]) / z,
            (h[1][0] * x + h[1][1] * y + h[1][2]) / z,
        )
    }
}
