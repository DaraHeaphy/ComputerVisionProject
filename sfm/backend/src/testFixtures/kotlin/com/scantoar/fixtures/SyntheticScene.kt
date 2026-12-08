package com.scantoar.fixtures

import com.scantoar.sfm.backend.Pixel
import com.scantoar.sfm.backend.PosedCamera
import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.Rigid
import com.scantoar.sfm.backend.math.Vec3
import com.scantoar.shared.DepthFrame
import com.scantoar.shared.FrontEnd
import com.scantoar.shared.Intrinsics
import com.scantoar.shared.Keyframe
import com.scantoar.shared.ScanVolume
import com.scantoar.shared.VerifiedPair
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// settings for a synthetic scan of a textured box on a table, seen from an arc of cameras
data class SyntheticConfig(
    val keyframes: Int = 24,
    val arcDegrees: Double = 240.0,
    val radius: Double = 0.55,
    val cameraHeight: Double = 0.35,
    val boxSize: Double = 0.2,
    val pointsPerFace: Int = 120,
    val groundPoints: Int = 150,
    val width: Int = 320,
    val height: Int = 240,
    val focal: Double = 280.0,
    val pixelNoise: Double = 0.0,
    val outlierFraction: Double = 0.0,
    val rotationOnly: Boolean = false,
    val arPoseNoiseMetres: Double = 0.0,
    val neighbourPairs: Int = 3,
    val withDepth: Boolean = false,
    val depthWidth: Int = 80,
    val depthHeight: Int = 60,
    val depthNoiseMetres: Double = 0.0,
    // share of depth pixels given wrong depth at low confidence, which fusion must reject
    val lowConfidenceFraction: Double = 0.05,
    val seed: Long = 7,
)

// a synthetic scan with ground truth; track id i is world point i
class SyntheticScene(
    val config: SyntheticConfig,
    val keyframes: List<Keyframe>,
    val pairs: List<VerifiedPair>,
    val volume: ScanVolume,
    val worldFromObject: Rigid,
    val worldPoints: List<Vec3>,
    // rgb 0..255 per world point
    val pointColors: List<IntArray>,
    // true for box points, false for table points
    val onBox: List<Boolean>,
    val trueWorldFromCamera: List<Rigid>,
    val planeY: Double,
) {
    // a front end that returns the scene's exact matches
    val frontEnd: FrontEnd get() = FrontEnd { pairs }

    // the ground-truth cameras
    fun trueCameras(): List<PosedCamera> =
        keyframes.indices.map { PosedCamera(keyframes[it].intrinsics, trueWorldFromCamera[it].inverse()) }

    companion object {
        // the box is offset and rotated so tests cannot pass by accident in an identity frame
        const val PLANE_Y = -1.2
        val OBJECT_ORIGIN = Vec3(0.4, PLANE_Y, -0.8)
        const val OBJECT_YAW_DEG = 25.0
        const val VOLUME_SIZE = 0.4f
        const val KEYFRAME_ID_OFFSET = 100

        // builds a scene from the given settings
        fun build(config: SyntheticConfig = SyntheticConfig()): SyntheticScene = Builder(config).build()
    }
}

// generates points, cameras, images, depth and matches for one scene
private class Builder(private val c: SyntheticConfig) {
    private val rng = Random(c.seed)
    private val worldFromObject = Rigid(
        Mat3.rotation(Vec3(0.0, 1.0, 0.0), Math.toRadians(SyntheticScene.OBJECT_YAW_DEG)),
        SyntheticScene.OBJECT_ORIGIN,
    )
    private val half = c.boxSize / 2

    // a surface point in the object frame with its normal and colour
    private class ScenePoint(val objectPos: Vec3, val objectNormal: Vec3, val rgb: IntArray, val onBox: Boolean)

    // assembles the complete scene
    fun build(): SyntheticScene {
        val points = makePoints()
        val worldPoints = points.map { worldFromObject.apply(it.objectPos) }
        val intrinsics = Intrinsics(
            c.focal.toFloat(), c.focal.toFloat(),
            c.width / 2f, c.height / 2f, c.width, c.height,
        )
        val worldFromCameras = makeCameraPoses()

        // observations[k] maps point index to its pixel in keyframe k
        val observations = worldFromCameras.map { worldFromCamera ->
            val cam = PosedCamera(intrinsics, worldFromCamera.inverse())
            val seen = HashMap<Int, Pixel>()
            for ((i, p) in points.withIndex()) {
                val w = worldPoints[i]
                if (!isVisible(p, w, cam.centre)) continue
                val px = cam.project(w) ?: continue
                if (px.u < 0 || px.v < 0 || px.u > c.width - 1 || px.v > c.height - 1) continue
                seen[i] = perturb(px)
            }
            seen
        }

        val keyframes = worldFromCameras.indices.map { k ->
            makeKeyframe(k, intrinsics, worldFromCameras[k], observations[k], points)
        }
        val pairs = makePairs(observations)
        val volume = ScanVolume(
            worldFromObject.toColumnMajor(),
            floatArrayOf(SyntheticScene.VOLUME_SIZE, SyntheticScene.VOLUME_SIZE, SyntheticScene.VOLUME_SIZE),
        )
        return SyntheticScene(
            c, keyframes, pairs, volume, worldFromObject, worldPoints,
            points.map { it.rgb }, points.map { it.onBox }, worldFromCameras, SyntheticScene.PLANE_Y,
        )
    }

    // random points on five box faces plus a ring of table points
    private fun makePoints(): List<ScenePoint> {
        val faces = listOf(
            Vec3(0.0, 1.0, 0.0) to intArrayOf(220, 60, 50),
            Vec3(1.0, 0.0, 0.0) to intArrayOf(60, 200, 70),
            Vec3(-1.0, 0.0, 0.0) to intArrayOf(50, 80, 220),
            Vec3(0.0, 0.0, 1.0) to intArrayOf(230, 210, 40),
            Vec3(0.0, 0.0, -1.0) to intArrayOf(200, 60, 200),
        )
        val points = ArrayList<ScenePoint>()
        for ((n, base) in faces) {
            repeat(c.pointsPerFace) {
                val a = (rng.nextDouble() * 2 - 1) * half * 0.95
                val b = rng.nextDouble() * c.boxSize * 0.95 + c.boxSize * 0.025
                val pos = when {
                    n.y > 0 -> Vec3(a, c.boxSize, (rng.nextDouble() * 2 - 1) * half * 0.95)
                    n.x != 0.0 -> Vec3(n.x * half, b, a)
                    else -> Vec3(a, b, n.z * half)
                }
                val shade = 0.6 + 0.4 * rng.nextDouble()
                points += ScenePoint(pos, n, IntArray(3) { (base[it] * shade).roundToInt() }, onBox = true)
            }
        }
        repeat(c.groundPoints) {
            val r = 0.13 + rng.nextDouble() * 0.22
            val t = rng.nextDouble() * 2 * Math.PI
            val grey = 90 + rng.nextInt(80)
            points += ScenePoint(Vec3(r * cos(t), 0.0, r * sin(t)), Vec3(0.0, 1.0, 0.0), intArrayOf(grey, grey, grey), onBox = false)
        }
        return points
    }

    // cameras on an arc looking at the box, or turning on the spot for rotation-only
    private fun makeCameraPoses(): List<Rigid> {
        val target = Vec3(0.0, 0.08, 0.0)
        return (0 until c.keyframes).map { k ->
            val f = if (c.keyframes == 1) 0.5 else k.toDouble() / (c.keyframes - 1)
            val (eye, look) = if (c.rotationOnly) {
                Vec3(0.0, c.cameraHeight, c.radius) to Vec3((f - 0.5) * 0.12, 0.08, 0.0)
            } else {
                val theta = Math.toRadians((f - 0.5) * c.arcDegrees)
                Vec3(c.radius * sin(theta), c.cameraHeight, c.radius * cos(theta)) to target
            }
            worldFromObject.compose(lookAt(eye, look))
        }
    }

    // objectFromCamera with opencv axes: z towards the target, y down
    private fun lookAt(eye: Vec3, target: Vec3): Rigid {
        val z = (target - eye).normalized()
        val x = (z cross Vec3(0.0, 1.0, 0.0)).normalized()
        val y = z cross x
        return Rigid(Mat3.fromColumns(x, y, z), eye)
    }

    // back-face test for box points, line-of-sight test through the box for table points
    private fun isVisible(p: ScenePoint, world: Vec3, cameraCentre: Vec3): Boolean {
        val normalWorld = worldFromObject.r * p.objectNormal
        if (normalWorld dot (cameraCentre - world) <= 0) return false
        if (p.onBox) return true
        val objectFromWorld = worldFromObject.inverse()
        val o = objectFromWorld.apply(cameraCentre)
        val d = objectFromWorld.apply(world) - o
        val hit = rayBox(o, d) ?: return true
        return hit >= 1.0 - 1e-6
    }

    // smallest positive ray parameter where o + t*d enters the box, or null
    fun rayBox(o: Vec3, d: Vec3): Double? {
        var tMin = Double.NEGATIVE_INFINITY
        var tMax = Double.POSITIVE_INFINITY
        val lo = doubleArrayOf(-half, 0.0, -half)
        val hi = doubleArrayOf(half, c.boxSize, half)
        val oo = doubleArrayOf(o.x, o.y, o.z)
        val dd = doubleArrayOf(d.x, d.y, d.z)
        for (a in 0 until 3) {
            if (abs(dd[a]) < 1e-12) {
                if (oo[a] < lo[a] || oo[a] > hi[a]) return null
                continue
            }
            var t1 = (lo[a] - oo[a]) / dd[a]
            var t2 = (hi[a] - oo[a]) / dd[a]
            if (t1 > t2) t1 = t2.also { t2 = t1 }
            tMin = maxOf(tMin, t1)
            tMax = minOf(tMax, t2)
            if (tMin > tMax) return null
        }
        return if (tMin > 1e-9) tMin else null
    }

    // adds pixel noise, or replaces the pixel with a random outlier
    private fun perturb(px: Pixel): Pixel {
        if (c.outlierFraction > 0 && rng.nextDouble() < c.outlierFraction) {
            return Pixel(rng.nextDouble() * (c.width - 1), rng.nextDouble() * (c.height - 1))
        }
        if (c.pixelNoise <= 0) return px
        val u = (px.u + rng.nextGaussian() * c.pixelNoise).coerceIn(0.0, c.width - 1.0)
        val v = (px.v + rng.nextGaussian() * c.pixelNoise).coerceIn(0.0, c.height - 1.0)
        return Pixel(u, v)
    }

    // keyframe with painted point colours, optional arcore pose noise and optional depth
    private fun makeKeyframe(
        k: Int,
        intrinsics: Intrinsics,
        worldFromCamera: Rigid,
        seen: Map<Int, Pixel>,
        points: List<ScenePoint>,
    ): Keyframe {
        val rgb = ByteArray(c.width * c.height * 3) { 128.toByte() }
        for ((i, px) in seen) {
            val idx = (px.v.roundToInt() * c.width + px.u.roundToInt()) * 3
            for (ch in 0 until 3) rgb[idx + ch] = points[i].rgb[ch].toByte()
        }
        val gray = ByteArray(c.width * c.height) { p ->
            val r = rgb[p * 3].toInt() and 0xFF
            val g = rgb[p * 3 + 1].toInt() and 0xFF
            val b = rgb[p * 3 + 2].toInt() and 0xFF
            (0.299 * r + 0.587 * g + 0.114 * b).roundToInt().toByte()
        }
        val arPose = if (c.arPoseNoiseMetres > 0) {
            val noise = Vec3(rng.nextGaussian(), rng.nextGaussian(), rng.nextGaussian()) * c.arPoseNoiseMetres
            Rigid(worldFromCamera.r, worldFromCamera.t + noise)
        } else {
            worldFromCamera
        }
        return Keyframe(
            id = SyntheticScene.KEYFRAME_ID_OFFSET + k,
            timestampNs = k * 100_000_000L,
            gray = gray,
            rgb = rgb,
            intrinsics = intrinsics,
            arWorldFromCamera = arPose.toColumnMajor(),
            depth = if (c.withDepth) makeDepth(worldFromCamera) else null,
        )
    }

    // ray-cast depth image of the box and table at the depth resolution
    private fun makeDepth(worldFromCamera: Rigid): DepthFrame {
        val sx = c.depthWidth.toDouble() / c.width
        val sy = c.depthHeight.toDouble() / c.height
        val di = Intrinsics(
            (c.focal * sx).toFloat(), (c.focal * sy).toFloat(),
            (c.width / 2.0 * sx).toFloat(), (c.height / 2.0 * sy).toFloat(),
            c.depthWidth, c.depthHeight,
        )
        val objectFromWorld = worldFromObject.inverse()
        val originObj = objectFromWorld.apply(worldFromCamera.t)
        val depth = ShortArray(c.depthWidth * c.depthHeight)
        val conf = ByteArray(c.depthWidth * c.depthHeight)
        for (v in 0 until c.depthHeight) {
            for (u in 0 until c.depthWidth) {
                // ray with unit camera z, so the ray parameter equals depth
                val dCam = Vec3((u - di.cx) / di.fx.toDouble(), (v - di.cy) / di.fy.toDouble(), 1.0)
                val dObj = objectFromWorld.r * (worldFromCamera.r * dCam)
                val tBox = rayBox(originObj, dObj)
                val tPlane = if (dObj.y < -1e-9) -originObj.y / dObj.y else null
                val (t, isBox) = when {
                    tBox != null && (tPlane == null || tBox <= tPlane) -> tBox to true
                    tPlane != null -> tPlane to false
                    else -> continue
                }
                if (t > 8.0) continue
                val i = v * c.depthWidth + u
                if (rng.nextDouble() < c.lowConfidenceFraction) {
                    depth[i] = (t * 500).roundToInt().coerceIn(1, 65535).toShort()
                    conf[i] = 40
                    continue
                }
                val noisy = t + rng.nextGaussian() * c.depthNoiseMetres
                depth[i] = (noisy * 1000).roundToInt().coerceIn(1, 65535).toShort()
                conf[i] = (if (isBox) 255 else 220).toByte()
            }
        }
        return DepthFrame(depth, conf, di)
    }

    // verified pairs between each keyframe and its next few neighbours
    private fun makePairs(observations: List<Map<Int, Pixel>>): List<VerifiedPair> {
        val pairs = ArrayList<VerifiedPair>()
        for (i in observations.indices) {
            for (j in i + 1..minOf(observations.size - 1, i + c.neighbourPairs)) {
                val common = observations[i].keys.intersect(observations[j].keys).sorted()
                if (common.size < 8) continue
                val a = FloatArray(common.size * 2)
                val b = FloatArray(common.size * 2)
                common.forEachIndexed { k, id ->
                    val pa = observations[i].getValue(id)
                    val pb = observations[j].getValue(id)
                    a[2 * k] = pa.u.toFloat()
                    a[2 * k + 1] = pa.v.toFloat()
                    b[2 * k] = pb.u.toFloat()
                    b[2 * k + 1] = pb.v.toFloat()
                }
                pairs += VerifiedPair(
                    SyntheticScene.KEYFRAME_ID_OFFSET + i,
                    SyntheticScene.KEYFRAME_ID_OFFSET + j,
                    a,
                    b,
                    common.toIntArray(),
                )
            }
        }
        return pairs
    }
}
