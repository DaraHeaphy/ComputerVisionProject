package com.scantoar.shared.fixture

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

/** Loads scans recorded in the format described in `fixtures/README.md`. */
object FixtureIO {
    const val SUPPORTED_FIXTURE_FORMAT_VERSION = 1

    private const val INDEX_FILE_NAME = "index.json"
    private const val FLOATS_IN_4X4_MATRIX = 16
    private const val FLOATS_IN_XYZ_SIZE = 3
    private const val BYTES_PER_GRAY_PIXEL = 1
    private const val BYTES_PER_RGB_PIXEL = 3
    private const val BYTES_PER_DEPTH_PIXEL = 2
    private const val BYTES_PER_CONFIDENCE_PIXEL = 1
    private const val MAXIMUM_PIXELS_PER_IMAGE = 100_000_000L

    /** A recorded scan: its keyframes in capture order and the scan volume the user placed. */
    class LoadedFixture(
        val keyframesInCaptureOrder: List<Keyframe>,
        val scanVolume: ScanVolume,
    )

    /** @throws IOException for a missing, malformed or inconsistent fixture, including bad JSON. */
    fun readFixtureFromDirectory(fixtureDirectory: File): LoadedFixture = try {
        parseFixtureDirectory(fixtureDirectory)
    } catch (malformedIndexJson: JSONException) {
        throw IOException(
            "Malformed $INDEX_FILE_NAME in $fixtureDirectory: ${malformedIndexJson.message}", malformedIndexJson,
        )
    }

    /** Reads index.json, checks the format version and loads the scan volume and every keyframe. */
    private fun parseFixtureDirectory(fixtureDirectory: File): LoadedFixture {
        val indexFile = File(fixtureDirectory, INDEX_FILE_NAME)
        if (!indexFile.isFile) throw IOException("No $INDEX_FILE_NAME in $fixtureDirectory")
        val indexJson = JSONObject(indexFile.readText(Charsets.UTF_8))

        val fixtureFormatVersion = indexJson.optInt("version", -1)
        if (fixtureFormatVersion != SUPPORTED_FIXTURE_FORMAT_VERSION) {
            throw IOException(
                "Unsupported fixture version $fixtureFormatVersion (expected $SUPPORTED_FIXTURE_FORMAT_VERSION)",
            )
        }

        val scanVolume = parseScanVolumeFromJson(indexJson.getJSONObject("scanVolume"))

        val keyframeJsonArray = indexJson.getJSONArray("keyframes")
        val keyframesInCaptureOrder = ArrayList<Keyframe>()
        for (keyframeIndex in 0 until keyframeJsonArray.length()) {
            val keyframeJson = keyframeJsonArray.getJSONObject(keyframeIndex)
            keyframesInCaptureOrder += readKeyframeFromJson(fixtureDirectory, keyframeJson)
        }

        val uniqueKeyframeIds = keyframesInCaptureOrder.map { keyframe -> keyframe.id }.toSet()
        if (uniqueKeyframeIds.size != keyframesInCaptureOrder.size) throw IOException("Duplicate keyframe ids")

        return LoadedFixture(keyframesInCaptureOrder, scanVolume)
    }

    /** Reads the volume's pose matrix and size, rejecting non-positive dimensions. */
    private fun parseScanVolumeFromJson(scanVolumeJson: JSONObject): ScanVolume {
        val scanVolume = ScanVolume(
            worldFromObject = parseFloatArrayWithExactLength(
                scanVolumeJson.getJSONArray("worldFromObject"), FLOATS_IN_4X4_MATRIX,
            ),
            sizeMetres = parseFloatArrayWithExactLength(
                scanVolumeJson.getJSONArray("sizeMetres"), FLOATS_IN_XYZ_SIZE,
            ),
        )
        if (scanVolume.sizeMetres.any { sizeInMetres -> sizeInMetres <= 0f }) {
            throw IOException("Scan volume dimensions must be positive")
        }
        return scanVolume
    }

    /** Reads one keyframe's metadata and its gray, RGB and optional depth files. */
    private fun readKeyframeFromJson(fixtureDirectory: File, keyframeJson: JSONObject): Keyframe {
        val colourCameraIntrinsics = parseIntrinsicsFromJson(keyframeJson.getJSONObject("intrinsics"))
        val imagePixelCount = colourCameraIntrinsics.width * colourCameraIntrinsics.height

        val hasDepth = keyframeJson.has("depth") && !keyframeJson.isNull("depth")
        val depthFrameOrNull =
            if (hasDepth) readDepthFrameFromJson(fixtureDirectory, keyframeJson.getJSONObject("depth")) else null

        return Keyframe(
            id = keyframeJson.getInt("id"),
            timestampNs = keyframeJson.getLong("timestampNs"),
            gray = readBinaryFileWithExactSize(
                fixtureDirectory, keyframeJson.getString("grayFile"), imagePixelCount * BYTES_PER_GRAY_PIXEL,
            ),
            rgb = readBinaryFileWithExactSize(
                fixtureDirectory, keyframeJson.getString("rgbFile"), imagePixelCount * BYTES_PER_RGB_PIXEL,
            ),
            intrinsics = colourCameraIntrinsics,
            arWorldFromCamera = parseFloatArrayWithExactLength(
                keyframeJson.getJSONArray("arWorldFromCamera"), FLOATS_IN_4X4_MATRIX,
            ),
            depth = depthFrameOrNull,
        )
    }

    /** Reads a depth frame: 16-bit little-endian millimetres plus 8-bit confidence, at the depth intrinsics' resolution. */
    private fun readDepthFrameFromJson(fixtureDirectory: File, depthJson: JSONObject): DepthFrame {
        val depthCameraIntrinsics = parseIntrinsicsFromJson(depthJson.getJSONObject("intrinsics"))
        val depthPixelCount = depthCameraIntrinsics.width * depthCameraIntrinsics.height
        val depthFileBytes = readBinaryFileWithExactSize(
            fixtureDirectory, depthJson.getString("depthMmFile"), depthPixelCount * BYTES_PER_DEPTH_PIXEL,
        )
        val confidenceFileBytes = readBinaryFileWithExactSize(
            fixtureDirectory, depthJson.getString("confidenceFile"), depthPixelCount * BYTES_PER_CONFIDENCE_PIXEL,
        )
        return DepthFrame(
            depthMm = convertLittleEndianBytesToShorts(depthFileBytes),
            confidence = confidenceFileBytes,
            intrinsics = depthCameraIntrinsics,
        )
    }

    /** Reads a file named in index.json, rejecting names with path separators and files of the wrong size. */
    private fun readBinaryFileWithExactSize(
        fixtureDirectory: File,
        fileNameFromIndex: String,
        expectedByteCount: Int,
    ): ByteArray {
        // A name like "../secret" would read outside the fixture folder.
        val fileNameLeavesFixtureFolder = fileNameFromIndex in setOf("", ".", "..") ||
            '/' in fileNameFromIndex || '\\' in fileNameFromIndex
        if (fileNameLeavesFixtureFolder) {
            throw IOException("Invalid file name '$fileNameFromIndex' (no path separators allowed)")
        }

        val binaryFile = File(fixtureDirectory, fileNameFromIndex)
        if (!binaryFile.isFile) throw IOException("Missing file $fileNameFromIndex")

        val fileBytes = binaryFile.readBytes()
        if (fileBytes.size != expectedByteCount) {
            throw IOException("$fileNameFromIndex is ${fileBytes.size} bytes, expected $expectedByteCount")
        }
        return fileBytes
    }

    /** Reads and validates camera intrinsics: positive size, positive finite focal lengths, finite principal point. */
    private fun parseIntrinsicsFromJson(intrinsicsJson: JSONObject): Intrinsics {
        val intrinsics = Intrinsics(
            fx = intrinsicsJson.getDouble("fx").toFloat(),
            fy = intrinsicsJson.getDouble("fy").toFloat(),
            cx = intrinsicsJson.getDouble("cx").toFloat(),
            cy = intrinsicsJson.getDouble("cy").toFloat(),
            width = intrinsicsJson.getInt("width"),
            height = intrinsicsJson.getInt("height"),
        )
        if (intrinsics.width <= 0 || intrinsics.height <= 0) throw IOException("Image size must be positive")
        if (intrinsics.width.toLong() * intrinsics.height > MAXIMUM_PIXELS_PER_IMAGE) {
            throw IOException("Image size ${intrinsics.width}x${intrinsics.height} is too large")
        }
        val focalLengthsArePositive =
            intrinsics.fx.isFinite() && intrinsics.fy.isFinite() && intrinsics.fx > 0f && intrinsics.fy > 0f
        if (!focalLengthsArePositive) throw IOException("Focal lengths must be positive and finite")
        if (!intrinsics.cx.isFinite() || !intrinsics.cy.isFinite()) throw IOException("Principal point must be finite")
        return intrinsics
    }

    /** Reads a JSON number array that must have exactly [expectedLength] finite entries. */
    private fun parseFloatArrayWithExactLength(jsonNumberArray: JSONArray, expectedLength: Int): FloatArray {
        if (jsonNumberArray.length() != expectedLength) {
            throw IOException("Expected $expectedLength numbers, got ${jsonNumberArray.length()}")
        }
        val parsedNumbers = FloatArray(expectedLength) { arrayIndex -> jsonNumberArray.getDouble(arrayIndex).toFloat() }
        if (!parsedNumbers.all { number -> number.isFinite() }) throw IOException("Numbers must be finite")
        return parsedNumbers
    }

    /** Decodes little-endian 16-bit values; ByteBuffer reads big-endian unless told otherwise. */
    private fun convertLittleEndianBytesToShorts(littleEndianBytes: ByteArray): ShortArray {
        val shortValues = ShortArray(littleEndianBytes.size / 2)
        ByteBuffer.wrap(littleEndianBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shortValues)
        return shortValues
    }
}
