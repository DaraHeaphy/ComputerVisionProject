package com.scantoar.storage

import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionReport
import com.scantoar.shared.ReconstructionResult
import com.scantoar.shared.ScannedModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.util.zip.CRC32

class ModelFileFormatException(message: String) : Exception(message)

class SavedScan(
    val model: ScannedModel,
    val reconstructionReport: ReconstructionReport?,
    val createdAtEpochMilliseconds: Long,
) {
    constructor(reconstructionResult: ReconstructionResult, createdAtEpochMilliseconds: Long) :
        this(reconstructionResult.model, reconstructionResult.report, createdAtEpochMilliseconds)
}

/**
 * Binary layout, version 1 (DataOutputStream, so big-endian):
 *   "S2AR" | short version | short optionalSectionFlags | long createdAt | int vertexCount | int triangleIndexCount
 *   float[3n] vertices | float[3n] colours | [float[3n] normals] | [int[] triangle indices] | [report]
 *   int CRC32 of every preceding byte
 */
object ScannedModelBinaryCodec {
    const val CURRENT_FILE_FORMAT_VERSION = 1
    const val MAXIMUM_VERTEX_COUNT = 5_000_000
    const val MAXIMUM_TRIANGLE_INDEX_COUNT = 30_000_000

    private val FILE_SIGNATURE_BYTES = "S2AR".toByteArray(Charsets.US_ASCII)
    private const val HEADER_BYTE_COUNT = 4 + 2 + 2 + 8 + 4 + 4
    private const val CHECKSUM_BYTE_COUNT = 4

    private const val HAS_TRIANGLE_INDICES_FLAG = 1
    private const val HAS_NORMALS_FLAG = 2
    private const val HAS_RECONSTRUCTION_REPORT_FLAG = 4

    fun encodeSavedScanToBytes(savedScan: SavedScan): ByteArray {
        val model = savedScan.model
        validateModelAgainstContract(model)
        val triangleIndices = model.indices
        val vertexNormals = model.normals
        val reconstructionReport = savedScan.reconstructionReport

        var optionalSectionFlags = 0
        if (triangleIndices != null) optionalSectionFlags = optionalSectionFlags or HAS_TRIANGLE_INDICES_FLAG
        if (vertexNormals != null) optionalSectionFlags = optionalSectionFlags or HAS_NORMALS_FLAG
        if (reconstructionReport != null) optionalSectionFlags = optionalSectionFlags or HAS_RECONSTRUCTION_REPORT_FLAG

        val fileBytes = ByteArrayOutputStream()
        val fileWriter = DataOutputStream(fileBytes)
        fileWriter.write(FILE_SIGNATURE_BYTES)
        fileWriter.writeShort(CURRENT_FILE_FORMAT_VERSION)
        fileWriter.writeShort(optionalSectionFlags)
        fileWriter.writeLong(savedScan.createdAtEpochMilliseconds)
        fileWriter.writeInt(model.vertices.size / 3)
        fileWriter.writeInt(triangleIndices?.size ?: 0)
        for (coordinate in model.vertices) fileWriter.writeFloat(coordinate)
        for (colourChannel in model.colors) fileWriter.writeFloat(colourChannel)
        if (vertexNormals != null) for (normalComponent in vertexNormals) fileWriter.writeFloat(normalComponent)
        if (triangleIndices != null) for (vertexIndex in triangleIndices) fileWriter.writeInt(vertexIndex)
        if (reconstructionReport != null) writeReconstructionReport(fileWriter, reconstructionReport)
        fileWriter.flush()

        val checksumOfPrecedingBytes = CRC32()
        checksumOfPrecedingBytes.update(fileBytes.toByteArray())
        fileWriter.writeInt(checksumOfPrecedingBytes.value.toInt())
        fileWriter.flush()
        return fileBytes.toByteArray()
    }

    /** @throws ModelFileFormatException for foreign, corrupted, truncated, oversized or invalid files. */
    fun decodeSavedScanFromBytes(fileBytes: ByteArray): SavedScan {
        val bytesBeforeChecksum = verifySignatureAndChecksumThenReturnContentLength(fileBytes)
        val fileReader = DataInputStream(ByteArrayInputStream(fileBytes, 0, bytesBeforeChecksum))
        try {
            val fileHeader = readAndValidateFileHeader(fileReader)
            val savedScan = readModelAndReportAfterHeader(fileReader, fileHeader)
            if (fileReader.available() != 0) throw ModelFileFormatException("Unexpected data after the model")
            return savedScan
        } catch (endOfFileReachedEarly: EOFException) {
            throw ModelFileFormatException("Truncated model file")
        } catch (contractViolation: IllegalArgumentException) {
            throw ModelFileFormatException(contractViolation.message ?: "Invalid model")
        }
    }

    private class SavedScanFileHeader(
        val createdAtEpochMilliseconds: Long,
        val vertexCount: Int,
        val triangleIndexCount: Int,
        val hasTriangleIndices: Boolean,
        val hasNormals: Boolean,
        val hasReconstructionReport: Boolean,
    )

    private fun verifySignatureAndChecksumThenReturnContentLength(fileBytes: ByteArray): Int {
        if (fileBytes.size < HEADER_BYTE_COUNT + CHECKSUM_BYTE_COUNT) {
            throw ModelFileFormatException("File too short (${fileBytes.size} bytes)")
        }
        if (!fileBytes.copyOf(FILE_SIGNATURE_BYTES.size).contentEquals(FILE_SIGNATURE_BYTES)) {
            throw ModelFileFormatException("Not a Scan-to-AR model file")
        }
        val bytesBeforeChecksum = fileBytes.size - CHECKSUM_BYTE_COUNT
        val storedChecksum = ByteBuffer.wrap(fileBytes, bytesBeforeChecksum, CHECKSUM_BYTE_COUNT).int
        val recomputedChecksum = CRC32()
        recomputedChecksum.update(fileBytes, 0, bytesBeforeChecksum)
        if (recomputedChecksum.value.toInt() != storedChecksum) {
            throw ModelFileFormatException("Checksum mismatch (file corrupted)")
        }
        return bytesBeforeChecksum
    }

    private fun readAndValidateFileHeader(fileReader: DataInputStream): SavedScanFileHeader {
        fileReader.skipBytes(FILE_SIGNATURE_BYTES.size)
        val fileFormatVersion = fileReader.readUnsignedShort()
        if (fileFormatVersion != CURRENT_FILE_FORMAT_VERSION) {
            throw ModelFileFormatException("Unsupported model file version $fileFormatVersion")
        }
        val optionalSectionFlags = fileReader.readUnsignedShort()
        val fileHeader = SavedScanFileHeader(
            createdAtEpochMilliseconds = fileReader.readLong(),
            vertexCount = fileReader.readInt(),
            triangleIndexCount = fileReader.readInt(),
            hasTriangleIndices = optionalSectionFlags and HAS_TRIANGLE_INDICES_FLAG != 0,
            hasNormals = optionalSectionFlags and HAS_NORMALS_FLAG != 0,
            hasReconstructionReport = optionalSectionFlags and HAS_RECONSTRUCTION_REPORT_FLAG != 0,
        )
        if (fileHeader.vertexCount !in 1..MAXIMUM_VERTEX_COUNT) {
            throw ModelFileFormatException("Bad vertex count ${fileHeader.vertexCount}")
        }
        if (fileHeader.triangleIndexCount !in 0..MAXIMUM_TRIANGLE_INDEX_COUNT) {
            throw ModelFileFormatException("Bad triangle index count ${fileHeader.triangleIndexCount}")
        }
        if (!fileHeader.hasTriangleIndices && fileHeader.triangleIndexCount != 0) {
            throw ModelFileFormatException("Triangle index count given without triangle indices")
        }
        return fileHeader
    }

    private fun readModelAndReportAfterHeader(fileReader: DataInputStream, fileHeader: SavedScanFileHeader): SavedScan {
        val floatsPerVertexAttribute = 3 * fileHeader.vertexCount
        val vertices = FloatArray(floatsPerVertexAttribute) { fileReader.readFloat() }
        val colours = FloatArray(floatsPerVertexAttribute) { fileReader.readFloat() }
        val normals =
            if (fileHeader.hasNormals) FloatArray(floatsPerVertexAttribute) { fileReader.readFloat() } else null
        val triangleIndices =
            if (fileHeader.hasTriangleIndices) IntArray(fileHeader.triangleIndexCount) { fileReader.readInt() } else null
        val reconstructionReport =
            if (fileHeader.hasReconstructionReport) readReconstructionReport(fileReader) else null

        val model = ScannedModel(vertices, colours, triangleIndices, normals)
        validateModelAgainstContract(model)
        return SavedScan(model, reconstructionReport, fileHeader.createdAtEpochMilliseconds)
    }

    /** The model rules from the team contract. Throws IllegalArgumentException naming the broken rule. */
    fun validateModelAgainstContract(model: ScannedModel) {
        require(model.vertices.isNotEmpty() && model.vertices.size % 3 == 0) { "Vertices must be non-empty xyz triples" }
        require(model.colors.size == model.vertices.size) { "Colours must have one rgb triple per vertex" }
        require(model.vertices.all { coordinate -> coordinate.isFinite() }) { "Non-finite vertex coordinate" }
        require(model.colors.all { colourChannel -> colourChannel.isFinite() && colourChannel in 0f..1f }) {
            "Colour outside [0,1]"
        }
        val vertexNormals = model.normals
        if (vertexNormals != null) {
            require(vertexNormals.size == model.vertices.size) { "Normals must have one triple per vertex" }
            require(vertexNormals.all { normalComponent -> normalComponent.isFinite() }) { "Non-finite normal" }
        }
        val triangleIndices = model.indices
        if (triangleIndices != null) {
            val vertexCount = model.vertices.size / 3
            require(triangleIndices.isNotEmpty() && triangleIndices.size % 3 == 0) {
                "Indices must be a non-empty list of triangle triples"
            }
            require(triangleIndices.all { vertexIndex -> vertexIndex in 0 until vertexCount }) { "Index out of range" }
        }
    }

    // A float cannot hold null, so a missing alignment error is stored as NaN.
    private fun writeReconstructionReport(fileWriter: DataOutputStream, reconstructionReport: ReconstructionReport) {
        fileWriter.writeByte(reconstructionReport.poseSource.ordinal)
        fileWriter.writeInt(reconstructionReport.registeredKeyframes)
        fileWriter.writeInt(reconstructionReport.totalKeyframes)
        fileWriter.writeInt(reconstructionReport.sparsePoints)
        fileWriter.writeFloat(reconstructionReport.meanReprojectionErrorPx)
        fileWriter.writeFloat(reconstructionReport.arAlignmentRmseMetres ?: Float.NaN)
        fileWriter.writeLong(reconstructionReport.processingMs)
    }

    private fun readReconstructionReport(fileReader: DataInputStream): ReconstructionReport {
        val poseSourceOrdinal = fileReader.readUnsignedByte()
        val poseSource = PoseSource.entries.getOrNull(poseSourceOrdinal)
            ?: throw ModelFileFormatException("Unknown pose source $poseSourceOrdinal")
        return ReconstructionReport(
            poseSource = poseSource,
            registeredKeyframes = fileReader.readInt(),
            totalKeyframes = fileReader.readInt(),
            sparsePoints = fileReader.readInt(),
            meanReprojectionErrorPx = fileReader.readFloat(),
            arAlignmentRmseMetres = fileReader.readFloat().takeUnless { storedValue -> storedValue.isNaN() },
            processingMs = fileReader.readLong(),
        )
    }
}
