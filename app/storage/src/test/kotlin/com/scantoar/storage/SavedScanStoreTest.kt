package com.scantoar.storage

import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionReport
import com.scantoar.shared.ReconstructionResult
import com.scantoar.shared.ScannedModel
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.CRC32
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SavedScanStoreTest {
    private val colouredTriangleModel = ScannedModel(
        vertices = floatArrayOf(-0.1f, 0f, -0.1f, 0.1f, 0f, -0.1f, 0.1f, 0.2f, 0.1f),
        colors = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
        indices = intArrayOf(0, 1, 2),
        normals = floatArrayOf(0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f),
    )
    private val sfmReconstructionReport = ReconstructionReport(PoseSource.SFM, 28, 30, 4123, 0.84f, 0.012f, 7450)
    private val savedScansDirectory: File = Files.createTempDirectory("saved-scans").toFile()
    private val savedScanStore = SavedScanStore(savedScansDirectory)

    @AfterTest
    fun deleteTemporaryDirectory() {
        savedScansDirectory.deleteRecursively()
    }

    @Test
    fun savedScanLoadsBackExactlyAfterCreatingANewStore() {
        val reconstructionResult = ReconstructionResult(colouredTriangleModel, sfmReconstructionReport)
        savedScanStore.saveScan("chair", SavedScan(reconstructionResult, 1_765_000_000_000))

        val loadedScan = SavedScanStore(savedScansDirectory).loadScan("chair")

        assertContentEquals(colouredTriangleModel.vertices, loadedScan.model.vertices)
        assertContentEquals(colouredTriangleModel.colors, loadedScan.model.colors)
        assertContentEquals(colouredTriangleModel.indices, loadedScan.model.indices)
        assertContentEquals(colouredTriangleModel.normals, loadedScan.model.normals)
        assertEquals(sfmReconstructionReport, loadedScan.reconstructionReport)
        assertEquals(1_765_000_000_000, loadedScan.createdAtEpochMilliseconds)
    }

    @Test
    fun scanWithoutReportOrAlignmentErrorLoadsBackWithThoseStillMissing() {
        val pointsOnlyModel = ScannedModel(colouredTriangleModel.vertices, colouredTriangleModel.colors)
        val arCorePoseReport =
            sfmReconstructionReport.copy(poseSource = PoseSource.ARCORE, arAlignmentRmseMetres = null)
        savedScanStore.saveScan("no report", SavedScan(pointsOnlyModel, null, 0))
        savedScanStore.saveScan("arcore poses", SavedScan(pointsOnlyModel, arCorePoseReport, 0))

        val scanWithoutReport = savedScanStore.loadScan("no report")
        assertNull(scanWithoutReport.reconstructionReport)
        assertNull(scanWithoutReport.model.indices)
        assertNull(scanWithoutReport.model.normals)
        assertEquals(arCorePoseReport, savedScanStore.loadScan("arcore poses").reconstructionReport)
    }

    @Test
    fun listingShowsNamesExactlyAsSavedNewestFirstAndDeletingRemovesTheScan() {
        savedScanStore.saveScan("shoe scan #1", SavedScan(colouredTriangleModel, null, 0))
        savedScanStore.saveScan("mug", SavedScan(colouredTriangleModel, null, 0))
        val shoeScanFile = savedScansDirectory.listFiles()!!.single { file -> !file.name.startsWith("mug") }
        shoeScanFile.setLastModified(1_000)

        assertEquals(listOf("mug", "shoe scan #1"), savedScanStore.listSavedScansNewestFirst().map { it.scanName })
        assertTrue(savedScanStore.deleteScan("mug"))
        assertFalse(savedScanStore.deleteScan("mug"))
        assertEquals(listOf("shoe scan #1"), savedScanStore.listSavedScansNewestFirst().map { it.scanName })
    }

    @Test
    fun namesDifferingOnlyInCasePunctuationOrPathCharactersKeepSeparateScans() {
        val scanNames = listOf("shoe scan", "Shoe Scan", "shoe_scan", "shoe.scan", "../shoe scan", "café")
        for ((scanIndex, scanName) in scanNames.withIndex()) {
            savedScanStore.saveScan(scanName, SavedScan(colouredTriangleModel, null, scanIndex.toLong()))
        }

        assertEquals(scanNames.toSet(), savedScanStore.listSavedScansNewestFirst().map { it.scanName }.toSet())
        for ((scanIndex, scanName) in scanNames.withIndex()) {
            assertEquals(scanIndex.toLong(), savedScanStore.loadScan(scanName).createdAtEpochMilliseconds)
        }
        val fileNamesIgnoringCase = savedScansDirectory.listFiles()!!.map { file -> file.name.lowercase() }.toSet()
        assertEquals(scanNames.size, fileNamesIgnoringCase.size)
    }

    @Test
    fun savingAgainUnderTheSameNameReplacesTheScan() {
        savedScanStore.saveScan("chair", SavedScan(colouredTriangleModel, null, 1))
        savedScanStore.saveScan("chair", SavedScan(colouredTriangleModel, null, 2))

        assertEquals(2, savedScanStore.loadScan("chair").createdAtEpochMilliseconds)
        assertEquals(listOf("chair"), savedScanStore.listSavedScansNewestFirst().map { it.scanName })
    }

    @Test
    fun damagedTruncatedAndForeignFilesAreRejectedWithAFormatError() {
        val savedScanFile = savedScanStore.saveScan("chair", SavedScan(colouredTriangleModel, null, 0))
        val validFileBytes = savedScanFile.readBytes()

        val bytesWithOneValueChanged = validFileBytes.copyOf()
        bytesWithOneValueChanged[30] = (bytesWithOneValueChanged[30] + 1).toByte()
        savedScanFile.writeBytes(bytesWithOneValueChanged)
        assertFailsWith<ModelFileFormatException> { savedScanStore.loadScan("chair") }

        savedScanFile.writeBytes(validFileBytes.copyOf(validFileBytes.size - 5))
        assertFailsWith<ModelFileFormatException> { savedScanStore.loadScan("chair") }

        savedScanFile.writeText("hello world, not a model")
        assertFailsWith<ModelFileFormatException> { savedScanStore.loadScan("chair") }
    }

    @Test
    fun unknownPoseSourceIsRejectedEvenWhenTheChecksumMatches() {
        val savedScanFile =
            savedScanStore.saveScan("chair", SavedScan(colouredTriangleModel, sfmReconstructionReport, 0))
        val fileBytes = savedScanFile.readBytes()
        val reportAndChecksumByteCount = 1 + 4 + 4 + 4 + 4 + 4 + 8 + 4
        val poseSourceByteOffset = fileBytes.size - reportAndChecksumByteCount
        fileBytes[poseSourceByteOffset] = 200.toByte()
        val bytesBeforeChecksum = fileBytes.size - 4
        val recomputedChecksum = CRC32().apply { update(fileBytes, 0, bytesBeforeChecksum) }
        ByteBuffer.wrap(fileBytes, bytesBeforeChecksum, 4).putInt(recomputedChecksum.value.toInt())
        savedScanFile.writeBytes(fileBytes)

        assertFailsWith<ModelFileFormatException> { savedScanStore.loadScan("chair") }
    }

    @Test
    fun loadingAMissingScanFailsWithAnIoError() {
        assertFailsWith<IOException> { savedScanStore.loadScan("never saved") }
    }

    @Test
    fun modelsBreakingTheContractAreRefusedAndNothingIsWritten() {
        val modelWithNotANumber = ScannedModel(floatArrayOf(Float.NaN, 0f, 0f), floatArrayOf(0f, 0f, 0f))
        val modelWithIndexPastLastVertex =
            ScannedModel(colouredTriangleModel.vertices, colouredTriangleModel.colors, intArrayOf(0, 1, 3))
        val modelWithColourAboveOne = ScannedModel(floatArrayOf(0f, 0f, 0f), floatArrayOf(2f, 0f, 0f))
        val emptyModel = ScannedModel(FloatArray(0), FloatArray(0))
        val modelWithEmptyTriangleList =
            ScannedModel(colouredTriangleModel.vertices, colouredTriangleModel.colors, indices = IntArray(0))
        val invalidModels = listOf(
            modelWithNotANumber,
            modelWithIndexPastLastVertex,
            modelWithColourAboveOne,
            emptyModel,
            modelWithEmptyTriangleList,
        )

        for (invalidModel in invalidModels) {
            assertFailsWith<IllegalArgumentException> {
                savedScanStore.saveScan(
                    "invalid", SavedScan(invalidModel, null, 0)
                )
            }
        }
        assertEquals(emptyList(), savedScanStore.listSavedScansNewestFirst())
    }
}
