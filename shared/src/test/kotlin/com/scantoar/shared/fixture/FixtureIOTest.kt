package com.scantoar.shared.fixture

import com.scantoar.shared.DepthFrame
import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FixtureIOTest {
    private val seededRandom = Random(1)
    private val colourCameraIntrinsics = Intrinsics(512.3f, 511.9f, 320.25f, 239.75f, 64, 48)
    private val depthCameraIntrinsics = Intrinsics(51.2f, 51.1f, 16f, 12f, 32, 24)
    private val expectedScanVolume = ScanVolume(FloatArray(16) { it.toFloat() / 7f }, floatArrayOf(0.5f, 0.4f, 0.3f))

    private val colourPixelCount = colourCameraIntrinsics.width * colourCameraIntrinsics.height
    private val depthPixelCount = depthCameraIntrinsics.width * depthCameraIntrinsics.height

    private val indexOfOnlyKeyframeWithDepth = 1

    private val expectedKeyframes = (0 until 3).map { keyframeIndex ->
        Keyframe(
            id = keyframeIndex, timestampNs = 123_456_789_000L + keyframeIndex,
            gray = seededRandom.nextBytes(colourPixelCount), rgb = seededRandom.nextBytes(colourPixelCount * 3),
            intrinsics = colourCameraIntrinsics,
            arWorldFromCamera = FloatArray(16) { seededRandom.nextFloat() - 0.5f },
            depth = if (keyframeIndex == indexOfOnlyKeyframeWithDepth) {
                DepthFrame(
                    depthMm = ShortArray(depthPixelCount) { seededRandom.nextInt(65536).toShort() },
                    confidence = seededRandom.nextBytes(depthPixelCount),
                    intrinsics = depthCameraIntrinsics,
                )
            } else {
                null
            },
        )
    }

    private val temporaryDirectoriesToDelete = ArrayList<File>()

    @AfterTest
    fun deleteTemporaryDirectories() =
        temporaryDirectoriesToDelete.forEach { directory -> directory.deleteRecursively() }

    private fun createTemporaryDirectory(prefix: String): File =
        Files.createTempDirectory(prefix).toFile().also { directory -> temporaryDirectoriesToDelete += directory }

    private fun createTemporaryFixtureDirectoryWithExpectedData(): File {
        val temporaryFixtureDirectory = createTemporaryDirectory("fixture")
        writeFixtureDirectoryInReadmeFormat(temporaryFixtureDirectory, expectedKeyframes, expectedScanVolume)
        return temporaryFixtureDirectory
    }

    @Test
    fun readFixtureFromDirectoryReturnsExactlyTheWrittenValues() {
        val loadedFixture = FixtureIO.readFixtureFromDirectory(createTemporaryFixtureDirectoryWithExpectedData())
        val loadedKeyframes = loadedFixture.keyframesInCaptureOrder
        assertEquals(expectedKeyframes.map { it.id }, loadedKeyframes.map { it.id })
        for ((expectedKeyframe, loadedKeyframe) in expectedKeyframes.zip(loadedKeyframes)) {
            assertEquals(expectedKeyframe.timestampNs, loadedKeyframe.timestampNs)
            assertEquals(expectedKeyframe.intrinsics, loadedKeyframe.intrinsics)
            assertContentEquals(expectedKeyframe.gray, loadedKeyframe.gray)
            assertContentEquals(expectedKeyframe.rgb, loadedKeyframe.rgb)
            assertContentEquals(expectedKeyframe.arWorldFromCamera, loadedKeyframe.arWorldFromCamera)
            val expectedDepth = expectedKeyframe.depth
            val loadedDepth = loadedKeyframe.depth
            assertEquals(expectedDepth == null, loadedDepth == null)
            if (expectedDepth != null && loadedDepth != null) {
                assertContentEquals(expectedDepth.depthMm, loadedDepth.depthMm)
                assertContentEquals(expectedDepth.confidence, loadedDepth.confidence)
                assertEquals(expectedDepth.intrinsics, loadedDepth.intrinsics)
            }
        }
        assertContentEquals(expectedScanVolume.worldFromObject, loadedFixture.scanVolume.worldFromObject)
        assertContentEquals(expectedScanVolume.sizeMetres, loadedFixture.scanVolume.sizeMetres)
    }

    @Test
    fun readFixtureFromDirectoryAcceptsTheFixturesReadmeExample() {
        val readmeExampleDirectory = createTemporaryDirectory("example")
        File(readmeExampleDirectory, "index.json").writeText(
            """
            {"version": 1,
             "scanVolume": {"worldFromObject": [1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1], "sizeMetres": [0.5,0.5,0.5]},
             "keyframes": [{"id": 0, "timestampNs": 1234567890123,
               "intrinsics": {"fx": 500.0, "fy": 500.0, "cx": 319.5, "cy": 239.5, "width": 640, "height": 480},
               "arWorldFromCamera": [1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0,1,1,1],
               "grayFile": "0-gray.bin", "rgbFile": "0-rgb.bin"}]}
            """.trimIndent(),
        )
        File(readmeExampleDirectory, "0-gray.bin").writeBytes(ByteArray(640 * 480))
        File(readmeExampleDirectory, "0-rgb.bin").writeBytes(ByteArray(640 * 480 * 3))
        val loadedFixture = FixtureIO.readFixtureFromDirectory(readmeExampleDirectory)
        assertEquals(1, loadedFixture.keyframesInCaptureOrder.size)
        assertEquals(-1f, loadedFixture.keyframesInCaptureOrder[0].arWorldFromCamera[5])
    }

    @Test
    fun readFixtureFromDirectoryRejectsUnsupportedVersionPathEscapeMalformedJsonAndWrongFileSize() {
        val fixtureDirectory = createTemporaryFixtureDirectoryWithExpectedData()
        val indexFile = File(fixtureDirectory, "index.json")
        val originalIndexText = indexFile.readText()

        indexFile.writeText(originalIndexText.replace("\"version\": 1", "\"version\": 2"))
        assertFailsWith<IOException> { FixtureIO.readFixtureFromDirectory(fixtureDirectory) }

        indexFile.writeText(originalIndexText.replace("\"0-gray.bin\"", "\"../0-gray.bin\""))
        assertFailsWith<IOException> { FixtureIO.readFixtureFromDirectory(fixtureDirectory) }

        indexFile.writeText(originalIndexText.replace("\"timestampNs\"", "\"misspelledTimestampNs\""))
        assertFailsWith<IOException> { FixtureIO.readFixtureFromDirectory(fixtureDirectory) }

        indexFile.writeText(originalIndexText.dropLast(10))
        assertFailsWith<IOException> { FixtureIO.readFixtureFromDirectory(fixtureDirectory) }

        indexFile.writeText(originalIndexText)
        val rgbFileWithWrongSize = File(fixtureDirectory, "2-rgb.bin")
        rgbFileWithWrongSize.writeBytes(ByteArray(10))
        assertFailsWith<IOException> { FixtureIO.readFixtureFromDirectory(fixtureDirectory) }
    }

    @Test
    fun readFixtureFromDirectoryRejectsWrongDepthSizeDuplicateIdsFlatScanVolumeAndZeroFocalLength() {
        val fixtureDirectory = createTemporaryFixtureDirectoryWithExpectedData()
        val indexFile = File(fixtureDirectory, "index.json")
        val originalIndexText = indexFile.readText()
        val indexEdits: List<(JSONObject) -> Unit> = listOf(
            { indexJson -> indexJson.getJSONArray("keyframes").getJSONObject(1).put("id", 0) },
            { indexJson -> indexJson.getJSONObject("scanVolume").getJSONArray("sizeMetres").put(1, 0.0) },
            { indexJson ->
                indexJson.getJSONArray("keyframes").getJSONObject(0).getJSONObject("intrinsics").put("fx", 0.0)
            },
        )

        for (editIndexJson in indexEdits) {
            val editedIndexJson = JSONObject(originalIndexText)
            editIndexJson(editedIndexJson)
            indexFile.writeText(editedIndexJson.toString())
            assertFailsWith<IOException> { FixtureIO.readFixtureFromDirectory(fixtureDirectory) }
        }

        indexFile.writeText(originalIndexText)
        File(fixtureDirectory, "$indexOfOnlyKeyframeWithDepth-depth.bin").writeBytes(ByteArray(10))
        assertFailsWith<IOException> { FixtureIO.readFixtureFromDirectory(fixtureDirectory) }
    }

    private fun writeFixtureDirectoryInReadmeFormat(
        fixtureDirectory: File,
        keyframesToWrite: List<Keyframe>,
        scanVolumeToWrite: ScanVolume,
    ) {
        val keyframeJsonArray = JSONArray()
        for (keyframe in keyframesToWrite) {
            File(fixtureDirectory, "${keyframe.id}-gray.bin").writeBytes(keyframe.gray)
            File(fixtureDirectory, "${keyframe.id}-rgb.bin").writeBytes(keyframe.rgb)
            val keyframeJson = JSONObject().put("id", keyframe.id).put("timestampNs", keyframe.timestampNs)
                .put("intrinsics", convertIntrinsicsToJson(keyframe.intrinsics))
                .put("arWorldFromCamera", convertFloatArrayToJson(keyframe.arWorldFromCamera))
                .put("grayFile", "${keyframe.id}-gray.bin").put("rgbFile", "${keyframe.id}-rgb.bin")
            val depthFrame = keyframe.depth
            if (depthFrame != null) {
                val littleEndianDepthBytes =
                    ByteBuffer.allocate(depthFrame.depthMm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                littleEndianDepthBytes.asShortBuffer().put(depthFrame.depthMm)
                File(fixtureDirectory, "${keyframe.id}-depth.bin").writeBytes(littleEndianDepthBytes.array())
                File(fixtureDirectory, "${keyframe.id}-confidence.bin").writeBytes(depthFrame.confidence)
                keyframeJson.put(
                    "depth",
                    JSONObject().put("intrinsics", convertIntrinsicsToJson(depthFrame.intrinsics))
                        .put("depthMmFile", "${keyframe.id}-depth.bin")
                        .put("confidenceFile", "${keyframe.id}-confidence.bin"),
                )
            }
            keyframeJsonArray.put(keyframeJson)
        }
        val indexJson = JSONObject().put("version", 1).put(
            "scanVolume",
            JSONObject().put("worldFromObject", convertFloatArrayToJson(scanVolumeToWrite.worldFromObject))
                .put("sizeMetres", convertFloatArrayToJson(scanVolumeToWrite.sizeMetres)),
        ).put("keyframes", keyframeJsonArray)
        File(fixtureDirectory, "index.json").writeText(indexJson.toString(2))
    }

    private fun convertIntrinsicsToJson(intrinsics: Intrinsics) =
        JSONObject().put("fx", intrinsics.fx.toDouble()).put("fy", intrinsics.fy.toDouble())
            .put("cx", intrinsics.cx.toDouble()).put("cy", intrinsics.cy.toDouble()).put("width", intrinsics.width)
            .put("height", intrinsics.height)

    private fun convertFloatArrayToJson(floatValues: FloatArray): JSONArray {
        val jsonNumberArray = JSONArray()
        for (floatValue in floatValues) jsonNumberArray.put(floatValue.toDouble())
        return jsonNumberArray
    }
}
