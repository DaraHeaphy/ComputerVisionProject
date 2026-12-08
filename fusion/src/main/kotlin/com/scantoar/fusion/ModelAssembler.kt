package com.scantoar.fusion

import com.scantoar.sfm.backend.Pixel
import com.scantoar.sfm.backend.SparseReconstruction
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import kotlin.math.abs
import kotlin.math.roundToInt

// coloured points in the scan volume's object frame
class ColoredPoints(val positions: FloatArray, val colors: FloatArray) {
    init {
        require(positions.size == colors.size && positions.size % 3 == 0)
    }

    val size get() = positions.size / 3

    // concatenates two point sets
    operator fun plus(other: ColoredPoints) = ColoredPoints(positions + other.positions, colors + other.colors)
}

// the scan volume as a crop box, tested in its object frame
class VolumeCrop(volume: ScanVolume, private val belowPlaneToleranceMetres: Double = 0.0) {
    init {
        require(volume.sizeMetres.size == 3 && volume.sizeMetres.all { it > 0f && it.isFinite() }) {
            "Scan volume needs three positive dimensions"
        }
    }

    val objectFromWorld: Rigid = Rigid.fromColumnMajor(volume.worldFromObject).inverse()
    private val halfX = volume.sizeMetres[0] / 2.0
    private val height = volume.sizeMetres[1].toDouble()
    private val halfZ = volume.sizeMetres[2] / 2.0

    // true when an object-frame point is inside the box and above the support plane
    fun contains(p: Vec3): Boolean =
        abs(p.x) <= halfX && abs(p.z) <= halfZ && p.y >= -belowPlaneToleranceMetres && p.y <= height
}

// turns sparse points into a coloured, cropped, object-frame point set (plan section 7, step 6)
class ModelAssembler(private val belowPlaneToleranceMetres: Double = 0.0) {

    // crops to the volume and colours each point from its earliest observing keyframe
    fun assemble(sparse: SparseReconstruction, volume: ScanVolume): ColoredPoints {
        val crop = VolumeCrop(volume, belowPlaneToleranceMetres)
        val positions = ArrayList<Float>()
        val colors = ArrayList<Float>()
        for (point in sparse.points) {
            // the volume frame already has its origin at the bottom centre, so no rescaling
            val local = crop.objectFromWorld.apply(point.position)
            if (!crop.contains(local)) continue
            val first = point.views.minBy { it.keyframe }
            val rgb = sampleColor(sparse.keyframes[first.keyframe], first.pixel)
            positions += listOf(local.x.toFloat(), local.y.toFloat(), local.z.toFloat())
            colors += rgb.toList()
        }
        return ColoredPoints(positions.toFloatArray(), colors.toFloatArray())
    }

    companion object {
        // nearest-pixel rgb in [0, 1], clamped to the image border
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
