package com.scantoar.fusion

import com.scantoar.sfm.backend.Pixel
import com.scantoar.sfm.backend.SparseReconstruction
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import kotlin.math.abs
import kotlin.math.roundToInt

/** Coloured points in the object-local frame of the scan volume. */
class ColoredPoints(val positions: FloatArray, val colors: FloatArray) {
    init {
        require(positions.size == colors.size && positions.size % 3 == 0)
    }

    val size get() = positions.size / 3

    operator fun plus(other: ColoredPoints) =
        ColoredPoints(positions + other.positions, colors + other.colors)

    companion object {
        val EMPTY = ColoredPoints(FloatArray(0), FloatArray(0))
    }
}

/** The scan volume as a crop box. Points are tested in its object-local frame. */
class VolumeCrop(volume: ScanVolume, private val belowPlaneToleranceMetres: Double = 0.0) {
    init {
        require(volume.sizeMetres.size == 3 && volume.sizeMetres.all { it > 0f && it.isFinite() }) {
            "Scan volume needs three positive dimensions"
        }
    }

    val objectFromWorld: Rigid = Rigid.fromColumnMajor(volume.worldFromObject).inverse()
    private val half = Vec3(volume.sizeMetres[0] / 2.0, volume.sizeMetres[1].toDouble(), volume.sizeMetres[2] / 2.0)

    /** x and z within ±size/2, y from the support plane (minus tolerance) up to the box top. */
    fun contains(objectPoint: Vec3): Boolean =
        abs(objectPoint.x) <= half.x && abs(objectPoint.z) <= half.z &&
            objectPoint.y >= -belowPlaneToleranceMetres && objectPoint.y <= half.y
}

/**
 * Turns a sparse reconstruction into a coloured, cropped, object-local point set
 * (plan section 7, step 6). The volume's frame already has its origin at the bottom
 * centre on the support plane, so expressing points in it fixes the origin without rescaling.
 */
class ModelAssembler(private val belowPlaneToleranceMetres: Double = 0.0) {

    fun assemble(sparse: SparseReconstruction, volume: ScanVolume): ColoredPoints {
        val crop = VolumeCrop(volume, belowPlaneToleranceMetres)
        val positions = ArrayList<Float>()
        val colors = ArrayList<Float>()
        for (point in sparse.points) {
            val local = crop.objectFromWorld.apply(point.position)
            if (!crop.contains(local)) continue
            val first = point.views.minBy { it.keyframe }
            val rgb = sampleColor(sparse.keyframes[first.keyframe], first.pixel)
            positions += local.x.toFloat(); positions += local.y.toFloat(); positions += local.z.toFloat()
            colors += rgb[0]; colors += rgb[1]; colors += rgb[2]
        }
        return ColoredPoints(positions.toFloatArray(), colors.toFloatArray())
    }

    companion object {
        /** Nearest-pixel RGB in [0, 1]; pixels outside the image are clamped to the border. */
        fun sampleColor(keyframe: Keyframe, pixel: Pixel): FloatArray {
            val w = keyframe.intrinsics.width
            val h = keyframe.intrinsics.height
            require(keyframe.rgb.size == w * h * 3) { "Keyframe ${keyframe.id} RGB size does not match its intrinsics" }
            val u = pixel.u.roundToInt().coerceIn(0, w - 1)
            val v = pixel.v.roundToInt().coerceIn(0, h - 1)
            val i = (v * w + u) * 3
            return FloatArray(3) { (keyframe.rgb[i + it].toInt() and 0xFF) / 255f }
        }
    }
}
