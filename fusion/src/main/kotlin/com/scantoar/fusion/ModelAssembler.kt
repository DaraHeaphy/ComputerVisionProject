package com.scantoar.fusion

import com.scantoar.sfm.backend.Pixel
import com.scantoar.sfm.backend.SparseReconstruction
import com.scantoar.sfm.backend.math.RigidTransform
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import kotlin.math.abs
import kotlin.math.roundToInt

/** A point cloud as flat XYZ positions in the scan volume's object frame and RGB colours in [0, 1]. */
class ColoredPoints(val positions: FloatArray, val colors: FloatArray) {
    init {
        require(positions.size == colors.size && positions.size % 3 == 0)
    }

    /** The number of points. */
    val size get() = positions.size / 3

    /** Concatenates two point clouds. */
    operator fun plus(other: ColoredPoints) = ColoredPoints(positions + other.positions, colors + other.colors)
}

/** Collects points one at a time and packs them into a [ColoredPoints]. */
class ColoredPointsBuilder {
    private val positions = ArrayList<Float>()
    private val colors = ArrayList<Float>()

    /** Appends one point and its RGB colour. */
    fun add(position: Vec3, rgb: FloatArray) {
        positions += listOf(position.x.toFloat(), position.y.toFloat(), position.z.toFloat())
        colors += rgb.toList()
    }

    /** Packs the collected points into flat arrays. */
    fun build() = ColoredPoints(positions.toFloatArray(), colors.toFloatArray())
}

/**
 * Tests whether points lie inside the scan volume.
 * The object frame has its origin at the bottom centre of the volume, on the support plane.
 *
 * @param belowPlaneToleranceMetres how far below the support plane a point may be and still count as inside.
 */
class VolumeCrop(volume: ScanVolume, private val belowPlaneToleranceMetres: Double = 0.0) {
    init {
        require(volume.sizeMetres.size == 3 && volume.sizeMetres.all { it > 0f && it.isFinite() }) {
            "Scan volume needs three positive dimensions"
        }
    }

    /** Maps AR-world points into the volume's object frame. */
    val objectFromWorld: RigidTransform = RigidTransform.fromColumnMajor(volume.worldFromObject).inverse()
    private val halfWidth = volume.sizeMetres[0] / 2.0
    private val height = volume.sizeMetres[1].toDouble()
    private val halfDepth = volume.sizeMetres[2] / 2.0

    /** True if [p], given in the object frame, is inside the box. */
    fun containsObjectFramePoint(p: Vec3): Boolean =
        abs(p.x) <= halfWidth && abs(p.z) <= halfDepth && p.y >= -belowPlaneToleranceMetres && p.y <= height
}

/** Turns the sparse reconstruction into a coloured point cloud inside the scan volume. */
class ModelAssembler(private val belowPlaneToleranceMetres: Double = 0.0) {

    /**
     * Moves every sparse point into the volume's object frame, drops those outside it and colours the rest
     * from the earliest keyframe that sees them, so every point gets a deterministic colour.
     */
    fun cropAndColourSparsePoints(sparse: SparseReconstruction, volume: ScanVolume): ColoredPoints {
        val crop = VolumeCrop(volume, belowPlaneToleranceMetres)
        val model = ColoredPointsBuilder()
        for (point in sparse.points) {
            val objectPosition = crop.objectFromWorld.transform(point.position)
            if (!crop.containsObjectFramePoint(objectPosition)) continue
            // the earliest keyframe gives every point a deterministic colour
            val earliest = point.views.minBy { it.keyframeIndex }
            model.add(objectPosition, nearestPixelColour(sparse.keyframes[earliest.keyframeIndex], earliest.pixel))
        }
        return model.build()
    }

    companion object {
        /** The RGB colour in [0, 1] of the keyframe pixel nearest to [pixel], clamped to the image border because a point may reproject just outside it. */
        fun nearestPixelColour(keyframe: Keyframe, pixel: Pixel): FloatArray {
            val width = keyframe.intrinsics.width
            val height = keyframe.intrinsics.height
            require(keyframe.rgb.size == width * height * 3) { "Keyframe ${keyframe.id} RGB size does not match its intrinsics" }
            val u = pixel.u.roundToInt().coerceIn(0, width - 1)
            val v = pixel.v.roundToInt().coerceIn(0, height - 1)
            val offset = (v * width + u) * 3
            return FloatArray(3) { (keyframe.rgb[offset + it].toInt() and 0xFF) / 255f }
        }
    }
}
