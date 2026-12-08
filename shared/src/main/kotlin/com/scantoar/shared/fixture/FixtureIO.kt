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

/**
 * Reads recorded scans ("fixtures") in the format described in `fixtures/README.md`,
 * version 1. This is the fixture LOADER from ticket N1. Writing fixtures is the
 * recorder's job (YOURNAME, ticket Y3), so there is deliberately no write method here.
 *
 * A fixture is a folder:
 *   index.json           all the small data: ids, timestamps, intrinsics, poses, scan box
 *   <id>-gray.bin        raw greyscale pixels, 1 byte each, row by row
 *   <id>-rgb.bin         raw colour pixels, 3 bytes (r, g, b) each, row by row
 *   <id>-depth.bin       optional: ARCore depth in millimetres, 2 bytes each (little-endian)
 *   <id>-confidence.bin  optional: depth confidence, 1 byte each
 * (The binary file names are whatever index.json says; the ones above are just examples.)
 *
 * Images are stored raw (not as JPEG) so the front end sees exactly the pixels the
 * phone saw: JPEG compression would add artefacts that change where ORB finds corners.
 *
 * The reader is strict on purpose: a wrong version, a file of the wrong size, a missing
 * file or a file name containing '/' or '\' gives an IOException naming the problem,
 * instead of a confusing crash later in the pipeline.
 *
 * Needs `org.json` at runtime: built into Android; add `org.json:json` to JVM tests.
 */
object FixtureIO {
    const val VERSION = 1
    private const val INDEX = "index.json"

    class Fixture(val keyframes: List<Keyframe>, val scanVolume: ScanVolume)

    /** Reads the fixture in [dir]. Throws [IOException] naming the first problem found. */
    fun read(dir: File): Fixture {
        val index = File(dir, INDEX)
        if (!index.isFile) throw IOException("No $INDEX in $dir")
        val root = JSONObject(index.readText(Charsets.UTF_8))

        val version = root.optInt("version", -1) // -1 if the key is missing
        if (version != VERSION) throw IOException("Unsupported fixture version $version (expected $VERSION)")

        val volumeJson = root.getJSONObject("scanVolume")
        val volume = ScanVolume(
            worldFromObject = floats(volumeJson.getJSONArray("worldFromObject"), 16),
            sizeMetres = floats(volumeJson.getJSONArray("sizeMetres"), 3),
        )
        if (volume.sizeMetres.any { it <= 0f }) throw IOException("Scan volume dimensions must be positive")

        val frames = root.getJSONArray("keyframes")
        val keyframes = ArrayList<Keyframe>()
        for (i in 0 until frames.length()) keyframes += readKeyframe(dir, frames.getJSONObject(i))

        if (keyframes.map { it.id }.toSet().size != keyframes.size) throw IOException("Duplicate keyframe ids")
        return Fixture(keyframes, volume)
    }

    private fun readKeyframe(dir: File, json: JSONObject): Keyframe {
        val intrinsics = intrinsicsFromJson(json.getJSONObject("intrinsics"))
        val pixels = intrinsics.width * intrinsics.height
        // "depth" is optional: absent, or present as JSON null, both mean "no depth".
        val depth = if (json.has("depth") && !json.isNull("depth")) readDepth(dir, json.getJSONObject("depth")) else null
        return Keyframe(
            id = json.getInt("id"),
            timestampNs = json.getLong("timestampNs"),
            gray = readPlane(dir, json.getString("grayFile"), pixels),
            rgb = readPlane(dir, json.getString("rgbFile"), pixels * 3),
            intrinsics = intrinsics,
            arWorldFromCamera = floats(json.getJSONArray("arWorldFromCamera"), 16),
            depth = depth,
        )
    }

    private fun readDepth(dir: File, json: JSONObject): DepthFrame {
        val intrinsics = intrinsicsFromJson(json.getJSONObject("intrinsics"))
        val pixels = intrinsics.width * intrinsics.height
        return DepthFrame(
            depthMm = littleEndianToShorts(readPlane(dir, json.getString("depthMmFile"), pixels * 2)),
            confidence = readPlane(dir, json.getString("confidenceFile"), pixels),
            intrinsics = intrinsics,
        )
    }

    /**
     * Reads one binary file and checks it has exactly [expectedBytes].
     * File names come from index.json, which we do not fully trust: a name like
     * "../../something" could read a file outside the fixture folder, so names with
     * path separators are refused.
     */
    private fun readPlane(dir: File, name: String, expectedBytes: Int): ByteArray {
        if (name.isEmpty() || '/' in name || '\\' in name || name == "." || name == "..") {
            throw IOException("Invalid file name '$name' (no path separators allowed)")
        }
        val file = File(dir, name)
        if (!file.isFile) throw IOException("Missing file $name")
        val bytes = file.readBytes()
        if (bytes.size != expectedBytes) throw IOException("$name is ${bytes.size} bytes, expected $expectedBytes")
        return bytes
    }

    // ---------- small helpers ----------

    private fun intrinsicsFromJson(j: JSONObject): Intrinsics {
        val i = Intrinsics(
            fx = j.getDouble("fx").toFloat(), fy = j.getDouble("fy").toFloat(),
            cx = j.getDouble("cx").toFloat(), cy = j.getDouble("cy").toFloat(),
            width = j.getInt("width"), height = j.getInt("height"),
        )
        if (i.width <= 0 || i.height <= 0) throw IOException("Image size must be positive")
        return i
    }

    // JSON numbers are doubles; toFloat() turns each back into the exact Float that was written.
    private fun floats(array: JSONArray, expected: Int): FloatArray {
        if (array.length() != expected) throw IOException("Expected $expected numbers, got ${array.length()}")
        return FloatArray(expected) { i -> array.getDouble(i).toFloat() }
    }

    // A Short is 2 bytes. "Little-endian" means the low byte comes first, which is what
    // Android, x86 and numpy (dtype '<u2') use. ByteBuffer defaults to big-endian, so we
    // must say so explicitly or every depth value would come out with its bytes swapped.
    private fun littleEndianToShorts(bytes: ByteArray): ShortArray {
        val values = ShortArray(bytes.size / 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(values)
        return values
    }
}
