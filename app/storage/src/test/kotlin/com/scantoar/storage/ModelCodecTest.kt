package com.scantoar.storage

import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionReport
import com.scantoar.shared.ScannedModel
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Laptop tests for saving and loading models. No Android or OpenCV needed. */
class ModelCodecTest {
    // Not really a cube: one coloured triangle is enough to exercise every field.
    private val cube = ScannedModel(
        vertices = floatArrayOf(-0.1f, 0f, -0.1f, 0.1f, 0f, -0.1f, 0.1f, 0.2f, 0.1f),
        colors = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
        indices = intArrayOf(0, 1, 2),
    )
    private val report = ReconstructionReport(PoseSource.SFM, 28, 30, 4123, 0.84f, 0.012f, 7450)

    /** Encoding then decoding must give back exactly what went in ("round trip"). */
    @Test
    fun roundTripIsExact() {
        val back = ModelCodec.decode(ModelCodec.encode(StoredModel(cube, report, 1_765_000_000_000)))
        assertContentEquals(cube.vertices, back.model.vertices)
        assertContentEquals(cube.colors, back.model.colors)
        assertContentEquals(cube.indices, back.model.indices)
        assertNull(back.model.normals)
        assertEquals(report, back.report)
        assertEquals(1_765_000_000_000, back.createdAtMs)
    }

    /** A null RMSE is stored as NaN; check it comes back as null, not NaN. */
    @Test
    fun nullRmseSurvives() {
        val r = report.copy(poseSource = PoseSource.ARCORE, arAlignmentRmseMetres = null)
        assertEquals(r, ModelCodec.decode(ModelCodec.encode(StoredModel(cube, r, 0))).report)
    }

    @Test
    fun corruptedTruncatedAndForeignFilesAreRejected() {
        val bytes = ModelCodec.encode(StoredModel(cube, null, 0))

        // One byte inside the vertex data changed: the checksum must catch it.
        val corrupted = bytes.copyOf()
        corrupted[30] = (corrupted[30] + 1).toByte()
        assertFailsWith<ModelFormatException> { ModelCodec.decode(corrupted) }

        // The end of the file is missing, as after an interrupted copy.
        assertFailsWith<ModelFormatException> { ModelCodec.decode(bytes.copyOf(bytes.size - 5)) }

        // Not our format at all, and an empty file.
        assertFailsWith<ModelFormatException> { ModelCodec.decode("hello world, not a model".toByteArray()) }
        assertFailsWith<ModelFormatException> { ModelCodec.decode(ByteArray(0)) }
    }

    /** encode() must refuse models that break the plan's rules, so bad files are never written. */
    @Test
    fun invalidModelsAreRefusedOnSave() {
        val nan = ScannedModel(floatArrayOf(Float.NaN, 0f, 0f), floatArrayOf(0f, 0f, 0f))
        val badIndex = ScannedModel(cube.vertices, cube.colors, intArrayOf(0, 1, 3))
        val empty = ScannedModel(FloatArray(0), FloatArray(0))
        listOf(nan, badIndex, empty).forEach { m ->
            assertFailsWith<IllegalArgumentException> { ModelCodec.encode(StoredModel(m, null, 0)) }
        }
    }

    @Test
    fun storeSavesListsAndReloads() {
        val dir = Files.createTempDirectory("models").toFile()
        val store = ModelStore(dir)
        store.save("shoe scan #1", StoredModel(cube, report, 1))
        // Spaces and '#' are not allowed in file names, so they become '_'.
        assertEquals(listOf("shoe_scan__1"), store.list().map { it.name })
        assertContentEquals(cube.vertices, store.load("shoe scan #1").model.vertices)
        // A damaged file must give a clear ModelFormatException, not a crash.
        dir.resolve("broken${ModelStore.EXT}").writeBytes(byteArrayOf(1, 2, 3))
        assertFailsWith<ModelFormatException> { store.load("broken") }
    }
}
