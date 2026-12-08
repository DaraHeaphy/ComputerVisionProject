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
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Laptop tests for the fixture loader. Uses tiny random images so they run in milliseconds.
 *
 * The real fixtures come from YOURNAME's recorder (Y3). Here a small test-only writer,
 * [writeFixture], produces folders in the same documented format (fixtures/README.md),
 * so we can check that every value is read back exactly.
 */
class FixtureIOTest {
    private val rnd = Random(1) // fixed seed: the "random" data is the same on every run
    private val k = Intrinsics(512.3f, 511.9f, 320.25f, 239.75f, 64, 48)
    private val dk = Intrinsics(51.2f, 51.1f, 16f, 12f, 32, 24)
    private val volume = ScanVolume(FloatArray(16) { it.toFloat() / 7f }, floatArrayOf(0.5f, 0.4f, 0.3f))

    // Three keyframes; only the middle one has depth, to test both cases.
    private val frames = (0 until 3).map { i ->
        Keyframe(
            id = i, timestampNs = 123_456_789_000L + i,
            gray = rnd.nextBytes(64 * 48), rgb = rnd.nextBytes(64 * 48 * 3), intrinsics = k,
            arWorldFromCamera = FloatArray(16) { rnd.nextFloat() - 0.5f },
            depth = if (i == 1) DepthFrame(
                ShortArray(32 * 24) { rnd.nextInt(65536).toShort() }, rnd.nextBytes(32 * 24), dk
            ) else null,
        )
    }

    private fun written(): File =
        Files.createTempDirectory("fixture").toFile().also { writeFixture(it, frames, volume) }

    /** Whatever is on disk must be read back exactly, down to the last bit of every float. */
    @Test
    fun readIsBitIdentical() {
        val back = FixtureIO.read(written())
        assertEquals(frames.map { it.id }, back.keyframes.map { it.id })
        for ((a, b) in frames.zip(back.keyframes)) {
            assertEquals(a.timestampNs, b.timestampNs)
            assertEquals(a.intrinsics, b.intrinsics)
            assertContentEquals(a.gray, b.gray)
            assertContentEquals(a.rgb, b.rgb)
            assertContentEquals(a.arWorldFromCamera, b.arWorldFromCamera)
            assertEquals(a.depth == null, b.depth == null)
            a.depth?.let {
                assertContentEquals(it.depthMm, b.depth!!.depthMm)
                assertContentEquals(it.confidence, b.depth!!.confidence)
                assertEquals(it.intrinsics, b.depth!!.intrinsics)
            }
        }
        assertContentEquals(volume.worldFromObject, back.scanVolume.worldFromObject)
        assertContentEquals(volume.sizeMetres, back.scanVolume.sizeMetres)
    }

    /** The example in fixtures/README.md must stay valid, so the docs never drift from the code. */
    @Test
    fun readsTheExampleFromFixturesReadme() {
        val dir = Files.createTempDirectory("example").toFile()
        File(dir, "index.json").writeText(
            """
            {"version": 1,
             "scanVolume": {"worldFromObject": [1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1], "sizeMetres": [0.5,0.5,0.5]},
             "keyframes": [{"id": 0, "timestampNs": 1234567890123,
               "intrinsics": {"fx": 500.0, "fy": 500.0, "cx": 319.5, "cy": 239.5, "width": 640, "height": 480},
               "arWorldFromCamera": [1,0,0,0, 0,-1,0,0, 0,0,-1,0, 0,1,1,1],
               "grayFile": "0-gray.bin", "rgbFile": "0-rgb.bin"}]}
            """.trimIndent(),
        )
        File(dir, "0-gray.bin").writeBytes(ByteArray(640 * 480))
        File(dir, "0-rgb.bin").writeBytes(ByteArray(640 * 480 * 3))
        val f = FixtureIO.read(dir)
        assertEquals(1, f.keyframes.size)
        assertEquals(-1f, f.keyframes[0].arWorldFromCamera[5])
    }

    @Test
    fun rejectsBadVersionsSizesAndPaths() {
        val dir = written()
        val index = File(dir, "index.json")
        val original = index.readText()

        // A future format version this code does not understand.
        index.writeText(original.replace("\"version\": 1", "\"version\": 2"))
        assertFailsWith<IOException> { FixtureIO.read(dir) }

        // A file name that tries to leave the fixture folder.
        index.writeText(original.replace("\"0-gray.bin\"", "\"../0-gray.bin\""))
        assertFailsWith<IOException> { FixtureIO.read(dir) }

        // A plane with the wrong number of bytes (10 instead of 64 * 48 * 3).
        index.writeText(original)
        File(dir, "2-rgb.bin").writeBytes(ByteArray(10))
        assertFailsWith<IOException> { FixtureIO.read(dir) }
    }

    // ---------- test-only writer, following fixtures/README.md ----------

    private fun writeFixture(dir: File, keyframes: List<Keyframe>, scanVolume: ScanVolume) {
        val frames = JSONArray()
        for (kf in keyframes) {
            File(dir, "${kf.id}-gray.bin").writeBytes(kf.gray)
            File(dir, "${kf.id}-rgb.bin").writeBytes(kf.rgb)
            val json = JSONObject().put("id", kf.id).put("timestampNs", kf.timestampNs)
                .put("intrinsics", intrinsicsJson(kf.intrinsics))
                .put("arWorldFromCamera", floatsJson(kf.arWorldFromCamera)).put("grayFile", "${kf.id}-gray.bin")
                .put("rgbFile", "${kf.id}-rgb.bin")
            val depth = kf.depth
            if (depth != null) {
                val depthBytes = ByteBuffer.allocate(depth.depthMm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                depthBytes.asShortBuffer().put(depth.depthMm)
                File(dir, "${kf.id}-depth.bin").writeBytes(depthBytes.array())
                File(dir, "${kf.id}-confidence.bin").writeBytes(depth.confidence)
                json.put(
                    "depth",
                    JSONObject().put("intrinsics", intrinsicsJson(depth.intrinsics))
                        .put("depthMmFile", "${kf.id}-depth.bin").put("confidenceFile", "${kf.id}-confidence.bin"),
                )
            }
            frames.put(json)
        }
        val root = JSONObject().put("version", 1).put(
            "scanVolume",
            JSONObject().put("worldFromObject", floatsJson(scanVolume.worldFromObject))
                .put("sizeMetres", floatsJson(scanVolume.sizeMetres)),
        ).put("keyframes", frames)
        File(dir, "index.json").writeText(root.toString(2))
    }

    private fun intrinsicsJson(i: Intrinsics) =
        JSONObject().put("fx", i.fx.toDouble()).put("fy", i.fy.toDouble()).put("cx", i.cx.toDouble())
            .put("cy", i.cy.toDouble()).put("width", i.width).put("height", i.height)

    private fun floatsJson(values: FloatArray): JSONArray {
        val array = JSONArray()
        for (v in values) array.put(v.toDouble())
        return array
    }
}
