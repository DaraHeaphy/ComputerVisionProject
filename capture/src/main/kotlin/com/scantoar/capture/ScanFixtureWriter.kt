package com.scantoar.capture

import com.scantoar.shared.DepthFrame
import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Saves a captured scan to disk in the fixture format that FixtureIO reads (see fixtures/README.md). */
internal object ScanFixtureWriter {
    /**
     * Writes the scan into a new uniquely named directory under [fixturesRoot].
     * Files are written to a hidden staging directory first and then renamed, so readers only ever see complete scans.
     *
     * @return the published fixture directory.
     * @throws IOException when the scan is invalid or a file cannot be written.
     */
    fun writeScanFixture(fixturesRoot: File, scan: CapturedScan): File {
        validateScanMetadata(scan)
        if (!fixturesRoot.isDirectory && !fixturesRoot.mkdirs() && !fixturesRoot.isDirectory) {
            throw IOException("Could not create fixture directory: $fixturesRoot")
        }

        val fixtureDirectoryName = "scan-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}"
        val publishedFixtureDirectory = File(fixturesRoot, fixtureDirectoryName)
        val stagingDirectory = File(fixturesRoot, ".$fixtureDirectoryName.in-progress")
        if (!stagingDirectory.mkdir()) throw IOException("Could not create fixture staging directory.")

        try {
            writeFixtureFiles(stagingDirectory, scan)
            // Publish with a same-directory rename so readers only see complete scans.
            if (publishedFixtureDirectory.exists() || !stagingDirectory.renameTo(publishedFixtureDirectory)) {
                throw IOException("Could not publish fixture directory: $publishedFixtureDirectory")
            }
            return publishedFixtureDirectory
        } catch (invalidFixtureJson: JSONException) {
            throw IOException("The fixture metadata could not be written as JSON.", invalidFixtureJson)
        } finally {
            stagingDirectory.deleteRecursively()
        }
    }

    /** Checks that the scan has keyframes with unique ids and a valid volume pose and size. */
    private fun validateScanMetadata(scan: CapturedScan) {
        if (scan.keyframesInCaptureOrder.isEmpty()) throw IOException("A fixture needs at least one keyframe.")
        val uniqueKeyframeIds = scan.keyframesInCaptureOrder.map { keyframe -> keyframe.id }.toSet()
        if (uniqueKeyframeIds.size != scan.keyframesInCaptureOrder.size) {
            throw IOException("Keyframe IDs in a fixture must be unique.")
        }
        val scanVolume = scan.scanVolume
        if (scanVolume.worldFromObject.size != MATRIX_FLOAT_COUNT) throw IOException("Expected a 4×4 volume pose.")
        if (scanVolume.sizeMetres.size != XYZ_FLOAT_COUNT || scanVolume.sizeMetres.any { it <= 0f || !it.isFinite() }) {
            throw IOException("Expected three positive scan volume dimensions.")
        }
    }

    /** Writes every keyframe's image files and then index.json. */
    private fun writeFixtureFiles(fixtureDirectory: File, scan: CapturedScan) {
        val keyframeIndex = JSONArray()
        for (keyframe in scan.keyframesInCaptureOrder) {
            keyframeIndex.put(writeKeyframeImageFilesAndBuildIndexEntry(fixtureDirectory, keyframe))
        }
        val fixtureIndex = JSONObject()
            .put("version", FIXTURE_FORMAT_VERSION)
            .put("scanVolume", scanVolumeToJson(scan.scanVolume))
            .put("keyframes", keyframeIndex)
        File(fixtureDirectory, INDEX_FILE_NAME).writeText(fixtureIndex.toString(2), Charsets.UTF_8)
    }

    /** Writes one keyframe's gray and RGB planes (and depth, if any) and returns its index.json entry. */
    private fun writeKeyframeImageFilesAndBuildIndexEntry(fixtureDirectory: File, keyframe: Keyframe): JSONObject {
        val expectedImagePixelCount = imagePixelCount(keyframe.intrinsics)
        if (
            keyframe.gray.size.toLong() != expectedImagePixelCount ||
            keyframe.rgb.size.toLong() != expectedImagePixelCount * RGB_BYTES_PER_PIXEL
        ) {
            throw IOException("Image plane sizes do not match intrinsics for keyframe ${keyframe.id}.")
        }
        if (keyframe.arWorldFromCamera.size != MATRIX_FLOAT_COUNT) {
            throw IOException("Expected a 4×4 camera pose for keyframe ${keyframe.id}.")
        }

        val grayFileName = "${keyframe.id}-gray.bin"
        val rgbFileName = "${keyframe.id}-rgb.bin"
        File(fixtureDirectory, grayFileName).writeBytes(keyframe.gray)
        File(fixtureDirectory, rgbFileName).writeBytes(keyframe.rgb)
        val keyframeIndexEntry = JSONObject()
            .put("id", keyframe.id)
            .put("timestampNs", keyframe.timestampNs)
            .put("intrinsics", intrinsicsToJson(keyframe.intrinsics))
            .put("arWorldFromCamera", floatArrayToJson(keyframe.arWorldFromCamera))
            .put("grayFile", grayFileName)
            .put("rgbFile", rgbFileName)
        keyframe.depth?.let { depthFrame ->
            val depthIndexEntry = writeDepthImageFilesAndBuildIndexEntry(fixtureDirectory, keyframe.id, depthFrame)
            keyframeIndexEntry.put("depth", depthIndexEntry)
        }
        return keyframeIndexEntry
    }

    /** Writes depth as 16-bit little-endian millimetres and confidence as bytes, and returns the depth index entry. */
    private fun writeDepthImageFilesAndBuildIndexEntry(
        fixtureDirectory: File,
        keyframeId: Int,
        depthFrame: DepthFrame,
    ): JSONObject {
        val expectedDepthPixelCount = imagePixelCount(depthFrame.intrinsics)
        if (
            depthFrame.depthMm.size.toLong() != expectedDepthPixelCount ||
            depthFrame.confidence.size.toLong() != expectedDepthPixelCount
        ) {
            throw IOException("Depth plane sizes do not match intrinsics for keyframe $keyframeId.")
        }
        val depthFileName = "$keyframeId-depth.bin"
        val confidenceFileName = "$keyframeId-confidence.bin"
        val depthByteCount = expectedDepthPixelCount * Short.SIZE_BYTES
        if (depthByteCount > Int.MAX_VALUE) throw IOException("Depth image is too large for keyframe $keyframeId.")
        val depthBytes = ByteBuffer.allocate(depthByteCount.toInt())
            .order(ByteOrder.LITTLE_ENDIAN)
        depthBytes.asShortBuffer().put(depthFrame.depthMm)
        File(fixtureDirectory, depthFileName).writeBytes(depthBytes.array())
        File(fixtureDirectory, confidenceFileName).writeBytes(depthFrame.confidence)
        return JSONObject()
            .put("intrinsics", intrinsicsToJson(depthFrame.intrinsics))
            .put("depthMmFile", depthFileName)
            .put("confidenceFile", confidenceFileName)
    }

    /** Width times height, rejecting non-positive sizes. */
    private fun imagePixelCount(intrinsics: Intrinsics): Long {
        if (intrinsics.width <= 0 || intrinsics.height <= 0) throw IOException("Image dimensions must be positive.")
        return intrinsics.width.toLong() * intrinsics.height
    }

    /** The scan volume as JSON. */
    private fun scanVolumeToJson(scanVolume: ScanVolume): JSONObject = JSONObject()
        .put("worldFromObject", floatArrayToJson(scanVolume.worldFromObject))
        .put("sizeMetres", floatArrayToJson(scanVolume.sizeMetres))

    /** Camera intrinsics as JSON. */
    private fun intrinsicsToJson(intrinsics: Intrinsics): JSONObject = JSONObject()
        .put("fx", intrinsics.fx.toDouble())
        .put("fy", intrinsics.fy.toDouble())
        .put("cx", intrinsics.cx.toDouble())
        .put("cy", intrinsics.cy.toDouble())
        .put("width", intrinsics.width)
        .put("height", intrinsics.height)

    /** A float array as a JSON number array. */
    private fun floatArrayToJson(values: FloatArray): JSONArray = JSONArray().apply {
        for (value in values) put(value.toDouble())
    }

    private const val FIXTURE_FORMAT_VERSION = 1
    private const val INDEX_FILE_NAME = "index.json"
    private const val MATRIX_FLOAT_COUNT = 16
    private const val XYZ_FLOAT_COUNT = 3
    private const val RGB_BYTES_PER_PIXEL = 3
}
