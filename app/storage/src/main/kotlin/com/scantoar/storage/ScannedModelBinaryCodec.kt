package com.scantoar.storage

import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionReport
import com.scantoar.shared.ScannedModel
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Binary layout, version 1, big-endian:
 *   "S2AR" | short version | short optionalSectionFlags | long createdAt | int vertexCount | int triangleIndexCount
 *   float[3n] vertices | float[3n] colours | [float[3n] normals] | [int[] triangle indices] | [report]
 *   int CRC32 of every preceding byte
 */
internal object ScannedModelBinaryCodec {
    const val CURRENT_FILE_FORMAT_VERSION = 1
    const val MAXIMUM_VERTEX_COUNT = 5_000_000
    const val MAXIMUM_TRIANGLE_INDEX_COUNT = 30_000_000

    private val FILE_SIGNATURE_BYTES = "S2AR".toByteArray(Charsets.US_ASCII)
    private const val HEADER_BYTE_COUNT = 4 + 2 + 2 + 8 + 4 + 4
    private const val CHECKSUM_BYTE_COUNT = 4
    private const val RECONSTRUCTION_REPORT_BYTE_COUNT = 1 + 4 + 4 + 4 + 4 + 4 + 8

    private const val HAS_TRIANGLE_INDICES_FLAG = 1
    private const val HAS_NORMALS_FLAG = 2
    private const val HAS_RECONSTRUCTION_REPORT_FLAG = 4

    /** Validates the model and encodes the scan in the layout above, ending with a CRC32 checksum. */
    fun encodeSavedScanToBytes(savedScan: SavedScan): ByteArray {
        ScannedModelContractValidator.validateModelAgainstContract(savedScan.model)
        val contentByteCount = countEncodedBytesBeforeChecksum(savedScan)
        val fileBuffer = ByteBuffer.allocate(contentByteCount + CHECKSUM_BYTE_COUNT).order(ByteOrder.BIG_ENDIAN)

        writeFileHeader(fileBuffer, savedScan)
        writeModelAndReport(fileBuffer, savedScan)

        val checksumOfPrecedingBytes = CRC32()
        checksumOfPrecedingBytes.update(fileBuffer.array(), 0, contentByteCount)
        fileBuffer.putInt(checksumOfPrecedingBytes.value.toInt())
        return fileBuffer.array()
    }

    /** The exact encoded size of the header, arrays and optional report, so the buffer is allocated once. */
    private fun countEncodedBytesBeforeChecksum(savedScan: SavedScan): Int {
        val model = savedScan.model
        val floatCount = model.vertices.size + model.colors.size + (model.normals?.size ?: 0)
        val triangleIndexCount = model.indices?.size ?: 0
        val reportByteCount = if (savedScan.reconstructionReport != null) RECONSTRUCTION_REPORT_BYTE_COUNT else 0
        return HEADER_BYTE_COUNT + Float.SIZE_BYTES * floatCount + Int.SIZE_BYTES * triangleIndexCount + reportByteCount
    }

    /** Writes the signature, version, optional-section flags, creation time and counts. */
    private fun writeFileHeader(fileBuffer: ByteBuffer, savedScan: SavedScan) {
        var optionalSectionFlags = 0
        if (savedScan.model.indices != null) optionalSectionFlags = optionalSectionFlags or HAS_TRIANGLE_INDICES_FLAG
        if (savedScan.model.normals != null) optionalSectionFlags = optionalSectionFlags or HAS_NORMALS_FLAG
        if (savedScan.reconstructionReport != null) {
            optionalSectionFlags = optionalSectionFlags or HAS_RECONSTRUCTION_REPORT_FLAG
        }
        fileBuffer.put(FILE_SIGNATURE_BYTES)
        fileBuffer.putShort(CURRENT_FILE_FORMAT_VERSION.toShort())
        fileBuffer.putShort(optionalSectionFlags.toShort())
        fileBuffer.putLong(savedScan.createdAtEpochMilliseconds)
        fileBuffer.putInt(savedScan.model.vertices.size / 3)
        fileBuffer.putInt(savedScan.model.indices?.size ?: 0)
    }

    /** Writes vertices, colours, then the optional normals, triangle indices and report. */
    private fun writeModelAndReport(fileBuffer: ByteBuffer, savedScan: SavedScan) {
        val model = savedScan.model
        putFloatsInBulk(fileBuffer, model.vertices)
        putFloatsInBulk(fileBuffer, model.colors)
        model.normals?.let { vertexNormals -> putFloatsInBulk(fileBuffer, vertexNormals) }
        model.indices?.let { triangleIndices -> putIntsInBulk(fileBuffer, triangleIndices) }
        savedScan.reconstructionReport?.let { reconstructionReport ->
            writeReconstructionReport(fileBuffer, reconstructionReport)
        }
    }

    /** @throws ModelFileFormatException for foreign, corrupted, truncated, oversized or invalid files. */
    fun decodeSavedScanFromBytes(fileBytes: ByteArray): SavedScan {
        val bytesBeforeChecksum = verifySignatureAndChecksumThenReturnContentLength(fileBytes)
        val fileReader = ByteBuffer.wrap(fileBytes, 0, bytesBeforeChecksum).order(ByteOrder.BIG_ENDIAN)
        try {
            val fileHeader = readAndValidateFileHeader(fileReader)
            val savedScan = readModelAndReportAfterHeader(fileReader, fileHeader)
            if (fileReader.hasRemaining()) throw ModelFileFormatException("Unexpected data after the model")
            return savedScan
        } catch (endOfFileReachedEarly: BufferUnderflowException) {
            throw ModelFileFormatException("Truncated model file")
        } catch (contractViolation: IllegalArgumentException) {
            throw ModelFileFormatException(contractViolation.message ?: "Invalid model")
        }
    }

    /** The decoded header fields. */
    private class SavedScanFileHeader(
        val createdAtEpochMilliseconds: Long,
        val vertexCount: Int,
        val triangleIndexCount: Int,
        val hasTriangleIndices: Boolean,
        val hasNormals: Boolean,
        val hasReconstructionReport: Boolean,
    )

    /** Checks the size, the "S2AR" signature and the CRC32, and returns how many bytes precede the checksum. */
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

    /** Reads the header and rejects unknown versions and out-of-range counts. */
    private fun readAndValidateFileHeader(fileReader: ByteBuffer): SavedScanFileHeader {
        fileReader.position(fileReader.position() + FILE_SIGNATURE_BYTES.size)
        val fileFormatVersion = fileReader.short.toInt() and 0xFFFF
        if (fileFormatVersion != CURRENT_FILE_FORMAT_VERSION) {
            throw ModelFileFormatException("Unsupported model file version $fileFormatVersion")
        }
        val optionalSectionFlags = fileReader.short.toInt() and 0xFFFF
        val fileHeader = SavedScanFileHeader(
            createdAtEpochMilliseconds = fileReader.long,
            vertexCount = fileReader.int,
            triangleIndexCount = fileReader.int,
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

    /** Reads the arrays and report named by the header and validates the resulting model. */
    private fun readModelAndReportAfterHeader(fileReader: ByteBuffer, fileHeader: SavedScanFileHeader): SavedScan {
        val floatsPerVertexAttribute = 3 * fileHeader.vertexCount
        val vertices = getFloatsInBulk(fileReader, floatsPerVertexAttribute)
        val colours = getFloatsInBulk(fileReader, floatsPerVertexAttribute)
        val normals = if (fileHeader.hasNormals) getFloatsInBulk(fileReader, floatsPerVertexAttribute) else null
        val triangleIndices =
            if (fileHeader.hasTriangleIndices) getIntsInBulk(fileReader, fileHeader.triangleIndexCount) else null
        val reconstructionReport =
            if (fileHeader.hasReconstructionReport) readReconstructionReport(fileReader) else null

        val model = ScannedModel(vertices, colours, triangleIndices, normals)
        ScannedModelContractValidator.validateModelAgainstContract(model)
        return SavedScan(model, reconstructionReport, fileHeader.createdAtEpochMilliseconds)
    }

    /**
     * Writes floats through a typed view. Bulk copies are far faster than one call per value; the view does not move
     * the parent buffer's position, so it is advanced by hand.
     */
    private fun putFloatsInBulk(fileBuffer: ByteBuffer, floatValues: FloatArray) {
        fileBuffer.asFloatBuffer().put(floatValues)
        fileBuffer.position(fileBuffer.position() + floatValues.size * Float.SIZE_BYTES)
    }

    /** Writes ints through a typed view and advances the buffer by hand, like [putFloatsInBulk]. */
    private fun putIntsInBulk(fileBuffer: ByteBuffer, intValues: IntArray) {
        fileBuffer.asIntBuffer().put(intValues)
        fileBuffer.position(fileBuffer.position() + intValues.size * Int.SIZE_BYTES)
    }

    /** Reads [floatCount] floats through a typed view; throws BufferUnderflowException if the file is too short. */
    private fun getFloatsInBulk(fileReader: ByteBuffer, floatCount: Int): FloatArray {
        if (fileReader.remaining() < floatCount.toLong() * Float.SIZE_BYTES) throw BufferUnderflowException()
        val floatValues = FloatArray(floatCount)
        fileReader.asFloatBuffer().get(floatValues)
        fileReader.position(fileReader.position() + floatCount * Float.SIZE_BYTES)
        return floatValues
    }

    /** Reads [intCount] ints through a typed view; throws BufferUnderflowException if the file is too short. */
    private fun getIntsInBulk(fileReader: ByteBuffer, intCount: Int): IntArray {
        if (fileReader.remaining() < intCount.toLong() * Int.SIZE_BYTES) throw BufferUnderflowException()
        val intValues = IntArray(intCount)
        fileReader.asIntBuffer().get(intValues)
        fileReader.position(fileReader.position() + intCount * Int.SIZE_BYTES)
        return intValues
    }

    /** Writes the report's fields. A float cannot hold null, so a missing alignment error is stored as NaN. */
    private fun writeReconstructionReport(fileBuffer: ByteBuffer, reconstructionReport: ReconstructionReport) {
        fileBuffer.put(reconstructionReport.poseSource.ordinal.toByte())
        fileBuffer.putInt(reconstructionReport.registeredKeyframes)
        fileBuffer.putInt(reconstructionReport.totalKeyframes)
        fileBuffer.putInt(reconstructionReport.sparsePoints)
        fileBuffer.putFloat(reconstructionReport.meanReprojectionErrorPx)
        fileBuffer.putFloat(reconstructionReport.arAlignmentRmseMetres ?: Float.NaN)
        fileBuffer.putLong(reconstructionReport.processingMs)
    }

    /** Reads the report, turning a stored NaN alignment error back into null. */
    private fun readReconstructionReport(fileReader: ByteBuffer): ReconstructionReport {
        val poseSourceOrdinal = fileReader.get().toInt() and 0xFF
        val poseSource = PoseSource.entries.getOrNull(poseSourceOrdinal)
            ?: throw ModelFileFormatException("Unknown pose source $poseSourceOrdinal")
        return ReconstructionReport(
            poseSource = poseSource,
            registeredKeyframes = fileReader.int,
            totalKeyframes = fileReader.int,
            sparsePoints = fileReader.int,
            meanReprojectionErrorPx = fileReader.float,
            arAlignmentRmseMetres = fileReader.float.takeUnless { storedValue -> storedValue.isNaN() },
            processingMs = fileReader.long,
        )
    }
}
