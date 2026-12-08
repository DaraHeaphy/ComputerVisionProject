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
 * Stand-in for the recorded fixture while we wait for it: turns ordinary photos
 * (JPEG/PNG) of a textured box into Keyframes, so the front end can be developed
 * and tested on a laptop before YOURNAME commits real phone captures.
 *
 * Two things are faked, because a plain photo does not contain them:
 *  - Intrinsics (the camera's focal length and centre, in pixels). We guess
 *    fx = fy = [focalFactor] * longer image side, and put the centre in the middle.
 *    0.75 is roughly right for a phone's main camera (about 26 mm equivalent).
 *    A wrong guess makes RANSAC a bit less strict but the matching still works.
 *  - The ARCore pose. We use the identity matrix; the front end never reads poses.
 */
object PhotoKeyframes {
    private val IDENTITY_4X4 = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    /**
     * Loads every photo in [dir], sorted by file name (so name them in capture order,
     * e.g. 01.jpg, 02.jpg ...). Photos larger than [maxSide] pixels are shrunk, which
     * keeps ORB fast and makes the sizes similar to the phone's camera frames.
     */
    fun load(dir: File, maxSide: Int = 1280, focalFactor: Float = 0.75f): List<Keyframe> {
        val photoExtensions = setOf("jpg", "jpeg", "png")
        val files = dir.listFiles { f -> f.extension.lowercase() in photoExtensions }
            ?.sortedBy { it.name }
            ?: throw IOException("Cannot list $dir")
        if (files.isEmpty()) throw IOException("No photos in $dir")

        val keyframes = ArrayList<Keyframe>()
        for ((id, file) in files.withIndex()) {
            // imread gives BGR (OpenCV's default channel order), or an empty Mat on failure.
            var bgr = Imgcodecs.imread(file.absolutePath, Imgcodecs.IMREAD_COLOR)
            if (bgr.empty()) throw IOException("Cannot decode ${file.name}")

            val scale = maxSide.toDouble() / maxOf(bgr.cols(), bgr.rows())
            if (scale < 1.0) {
                val smaller = Mat()
                // INTER_AREA averages pixels together, the best choice when shrinking.
                Imgproc.resize(bgr, smaller, Size(), scale, scale, Imgproc.INTER_AREA)
                bgr.release()
                bgr = smaller
            }
            val width = bgr.cols()
            val height = bgr.rows()

            // Keyframe wants raw bytes: RGB (3 bytes per pixel) and grey (1 byte per pixel).
            val rgb = Mat()
            Imgproc.cvtColor(bgr, rgb, Imgproc.COLOR_BGR2RGB)
            val gray = Mat()
            Imgproc.cvtColor(bgr, gray, Imgproc.COLOR_BGR2GRAY)
            val rgbBytes = ByteArray(width * height * 3)
            rgb.get(0, 0, rgbBytes) // copy from native memory into the Kotlin array
            val grayBytes = ByteArray(width * height)
            gray.get(0, 0, grayBytes)
            bgr.release()
            rgb.release()
            gray.release()

            val focal = focalFactor * maxOf(width, height)
            keyframes += Keyframe(
                id = id,
                timestampNs = id * 1_000_000_000L, // pretend one photo per second
                gray = grayBytes,
                rgb = rgbBytes,
                intrinsics = Intrinsics(focal, focal, width / 2f, height / 2f, width, height),
                arWorldFromCamera = IDENTITY_4X4.copyOf(),
            )
        }
        return keyframes
    }
}
