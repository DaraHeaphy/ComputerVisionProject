package com.scantoar.storage

import com.scantoar.shared.PoseSource
import com.scantoar.shared.ReconstructionReport
import com.scantoar.shared.ScannedModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.util.zip.CRC32

/** Thrown when a file is not a valid saved model (corrupted, truncated, wrong format...). */
class ModelFormatException(message: String) : Exception(message)

/** Everything we save for one scan. [report] is optional so a model from any source can be saved. */
class StoredModel(val model: ScannedModel, val report: ReconstructionReport?, val createdAtMs: Long)

/**
 * Turns a [ScannedModel] into bytes and back (plan v3: "versioned binary in app-private
 * storage"). Pure Kotlin with no Android code, so it is unit-tested on the laptop.
 *
 * WHY BINARY AND NOT JSON?
 * A model has hundreds of thousands of floats. As text each float takes ~10 characters
 * and has to be parsed; in binary it is exactly 4 bytes and is read straight back.
 *
 * FILE LAYOUT (version 1). Written with DataOutputStream, which always uses big-endian
 * byte order, so the file reads the same on every machine.
 *
 *   HEADER
 *     4 bytes   "S2AR"           "magic number": lets us spot a file that is not ours
 *     short     version          bumped if the layout ever changes
 *     short     flags            which optional sections follow (see FLAG_* below)
 *     long      createdAtMs
 *     int       vertexCount (n)
 *     int       indexCount       0 if there are no triangles
 *   BODY
 *     float[3n] vertices         x, y, z for each vertex
 *     float[3n] colors           r, g, b for each vertex, each 0..1
 *     float[3n] normals          only if FLAG_NORMALS
 *     int[indexCount] indices    only if FLAG_INDICES (3 per triangle)
 *     report                     only if FLAG_REPORT (see writeReport)
 *   FOOTER
 *     int       CRC32 checksum of every byte before it
 *
 * The CRC is a fingerprint of the file's bytes. If a single bit changes (a bad write,
 * a truncated copy), the fingerprint no longer matches and we refuse the file
 * instead of showing a garbled model.
 */
object ModelCodec {
    private val MAGIC = "S2AR".toByteArray(Charsets.US_ASCII)
    const val VERSION: Int = 1

    // Flags are single bits so they can be combined: 1 = 001, 2 = 010, 4 = 100.
    // "flags or FLAG_X" switches bit X on; "flags and FLAG_X != 0" tests it.
    private const val FLAG_INDICES = 1
    private const val FLAG_NORMALS = 2
    private const val FLAG_REPORT = 4

    /** Refuse absurd sizes before allocating (a 1 cm voxel grid of a 1.5 m box is ~3.4 M cells). */
    const val MAX_VERTICES = 5_000_000
    const val MAX_INDICES = 30_000_000

    fun encode(stored: StoredModel): ByteArray {
        val m = stored.model
        validate(m) // never write a file we would refuse to read
        val vertexCount = m.vertices.size / 3
        val indices = m.indices
        val normals = m.normals
        val report = stored.report

        var flags = 0
        if (indices != null) flags = flags or FLAG_INDICES
        if (normals != null) flags = flags or FLAG_NORMALS
        if (report != null) flags = flags or FLAG_REPORT

        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        out.write(MAGIC)
        out.writeShort(VERSION)
        out.writeShort(flags)
        out.writeLong(stored.createdAtMs)
        out.writeInt(vertexCount)
        out.writeInt(indices?.size ?: 0)

        for (x in m.vertices) out.writeFloat(x)
        for (c in m.colors) out.writeFloat(c)
        if (normals != null) for (x in normals) out.writeFloat(x)
        if (indices != null) for (i in indices) out.writeInt(i)
        if (report != null) writeReport(out, report)

        out.flush()
        val crc = CRC32()
        crc.update(bytes.toByteArray())
        out.writeInt(crc.value.toInt()) // CRC32 is 32 bits, so it fits in an Int
        out.flush()
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): StoredModel {
        // 1. Check the fingerprint before trusting anything inside the file.
        val headerSize = 4 + 2 + 2 + 8 + 4 + 4
        if (bytes.size < headerSize + 4) throw ModelFormatException("File too short (${bytes.size} bytes)")
        val bodyLength = bytes.size - 4
        val storedCrc = ByteBuffer.wrap(bytes, bodyLength, 4).int // ByteBuffer is big-endian by default too
        val crc = CRC32()
        crc.update(bytes, 0, bodyLength)
        if (crc.value.toInt() != storedCrc) {
            // Check the magic first so a foreign file gets a clearer message than "corrupted".
            if (!bytes.copyOf(4).contentEquals(MAGIC)) throw ModelFormatException("Not a Scan-to-AR model file")
            throw ModelFormatException("Checksum mismatch (file corrupted)")
        }

        // 2. Read the fields back in exactly the order encode() wrote them.
        val input = DataInputStream(ByteArrayInputStream(bytes, 0, bodyLength))
        try {
            val magic = ByteArray(4)
            input.readFully(magic)
            if (!magic.contentEquals(MAGIC)) throw ModelFormatException("Not a Scan-to-AR model file")
            val version = input.readUnsignedShort()
            if (version != VERSION) throw ModelFormatException("Unsupported model version $version")
            val flags = input.readUnsignedShort()
            val createdAt = input.readLong()
            val vertexCount = input.readInt()
            val indexCount = input.readInt()
            if (vertexCount !in 1..MAX_VERTICES) throw ModelFormatException("Bad vertex count $vertexCount")
            if (indexCount !in 0..MAX_INDICES) throw ModelFormatException("Bad index count $indexCount")

            val hasIndices = flags and FLAG_INDICES != 0
            val hasNormals = flags and FLAG_NORMALS != 0
            val hasReport = flags and FLAG_REPORT != 0
            if (!hasIndices && indexCount != 0) throw ModelFormatException("Index count without index flag")

            val vertices = FloatArray(3 * vertexCount) { input.readFloat() }
            val colors = FloatArray(3 * vertexCount) { input.readFloat() }
            val normals = if (hasNormals) FloatArray(3 * vertexCount) { input.readFloat() } else null
            val indices = if (hasIndices) IntArray(indexCount) { input.readInt() } else null
            val report = if (hasReport) readReport(input) else null

            // Every byte should have been used. Leftovers mean the header lied about the sizes.
            if (input.available() != 0) throw ModelFormatException("Unexpected extra data at end of file")

            val model = ScannedModel(vertices, colors, indices, normals)
            validate(model)
            return StoredModel(model, report, createdAt)
        } catch (e: EOFException) {
            // The header promised more data than the file contains.
            throw ModelFormatException("Truncated model file")
        } catch (e: IllegalArgumentException) {
            // validate() failed: the bytes were fine but the model makes no sense.
            throw ModelFormatException(e.message ?: "Invalid model")
        }
    }

    // The report is stored field by field. arAlignmentRmseMetres can be null, and a float
    // cannot hold "null", so we store NaN ("not a number") instead and turn it back on read.
    private fun writeReport(out: DataOutputStream, r: ReconstructionReport) {
        out.writeByte(r.poseSource.ordinal) // enum position: SFM = 0, ARCORE = 1
        out.writeInt(r.registeredKeyframes)
        out.writeInt(r.totalKeyframes)
        out.writeInt(r.sparsePoints)
        out.writeFloat(r.meanReprojectionErrorPx)
        out.writeFloat(r.arAlignmentRmseMetres ?: Float.NaN)
        out.writeLong(r.processingMs)
    }

    private fun readReport(input: DataInputStream): ReconstructionReport {
        val sourceOrdinal = input.readUnsignedByte()
        val source = PoseSource.entries.getOrNull(sourceOrdinal)
            ?: throw ModelFormatException("Bad pose source $sourceOrdinal")
        return ReconstructionReport(
            poseSource = source,
            registeredKeyframes = input.readInt(),
            totalKeyframes = input.readInt(),
            sparsePoints = input.readInt(),
            meanReprojectionErrorPx = input.readFloat(),
            arAlignmentRmseMetres = input.readFloat().takeUnless { it.isNaN() },
            processingMs = input.readLong(),
        )
    }

    /**
     * The model rules from plan v3 section 4. Throws IllegalArgumentException
     * (via `require`) with the reason when a rule is broken.
     */
    fun validate(m: ScannedModel) {
        require(m.vertices.isNotEmpty() && m.vertices.size % 3 == 0) { "Vertices must be non-empty xyz triples" }
        require(m.colors.size == m.vertices.size) { "Colors must have one rgb triple per vertex" }
        // Kotlin cannot "smart cast" a nullable property from another module (it might change
        // between the null check and the use), so copy it into a local val first.
        val normals = m.normals
        require(normals == null || normals.size == m.vertices.size) { "Normals must have one triple per vertex" }
        require(m.vertices.all { it.isFinite() }) { "Non-finite vertex coordinate" } // rejects NaN and infinity
        require(m.colors.all { it.isFinite() && it in 0f..1f }) { "Colour outside [0,1]" }
        require(normals == null || normals.all { it.isFinite() }) { "Non-finite normal" }
        val indices = m.indices
        if (indices != null) {
            val vertexCount = m.vertices.size / 3
            require(indices.size % 3 == 0) { "Indices must be triangle triples" }
            require(indices.all { it in 0 until vertexCount }) { "Index out of range" }
        }
    }
}
