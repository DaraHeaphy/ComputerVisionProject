package com.scantoar.fixtures

import com.scantoar.sfm.backend.Pixel
import com.scantoar.sfm.backend.PosedCamera
import com.scantoar.sfm.backend.math.Mat3
import com.scantoar.sfm.backend.math.RigidTransform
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

// a textured box on a table, photographed from an arc of cameras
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
    // these pixels get wrong depth at low confidence, so fusion must reject them
    val lowConfidenceFraction: Double = 0.05,
    val seed: Long = 7,
)

// track id i is world point i
class SyntheticScene(
    val config: SyntheticConfig,
    val keyframes: List<Keyframe>,
    val pairs: List<VerifiedPair>,
    val volume: ScanVolume,
    val worldFromObject: RigidTransform,
    val worldPoints: List<Vec3>,
    val pointColorsRgb255: List<IntArray>,
    val trueWorldFromCamera: List<RigidTransform>,
) {
    val frontEnd: FrontEnd get() = FrontEnd { pairs }

    fun trueCameras(): List<PosedCamera> =
        keyframes.indices.map { PosedCamera(keyframes[it].intrinsics, trueWorldFromCamera[it].inverse()) }

    companion object {
        // offset and rotated so tests cannot pass by accident in an identity frame
        const val PLANE_Y = -1.2
        val OBJECT_ORIGIN = Vec3(0.4, PLANE_Y, -0.8)
        const val OBJECT_YAW_DEG = 25.0
        const val VOLUME_SIZE = 0.4f
        // ids differ from list indices so index/id mix-ups are caught
        const val KEYFRAME_ID_OFFSET = 100

        fun build(config: SyntheticConfig = SyntheticConfig()): SyntheticScene = SceneGenerator(config).generate()
    }
}

private class ScenePoint(val objectPosition: Vec3, val objectNormal: Vec3, val rgb255: IntArray, val isOnBox: Boolean)

private class SceneGenerator(private val config: SyntheticConfig) {
    private val random = Random(config.seed)
    private val worldFromObject = RigidTransform(
        Mat3.rotationAbout(Vec3(0.0, 1.0, 0.0), Math.toRadians(SyntheticScene.OBJECT_YAW_DEG)),
        SyntheticScene.OBJECT_ORIGIN,
    )
    private val objectFromWorld = worldFromObject.inverse()
    private val halfBox = config.boxSize / 2
    private val intrinsics = Intrinsics(
        config.focal.toFloat(), config.focal.toFloat(),
        config.width / 2f, config.height / 2f, config.width, config.height,
    )

    fun generate(): SyntheticScene {
        val points = boxPoints() + tablePoints()
        val worldPoints = points.map { worldFromObject.transform(it.objectPosition) }
        val worldFromCameras = cameraPoses()
        val pixelsByKeyframe = worldFromCameras.map { observePoints(it, points, worldPoints) }
        val keyframes = worldFromCameras.indices.map { k -> keyframeWithPaintedImageArCorePoseAndDepth(k, worldFromCameras[k], pixelsByKeyframe[k], points) }
        val volumeSize = SyntheticScene.VOLUME_SIZE
        return SyntheticScene(
            config = config,
            keyframes = keyframes,
            pairs = verifiedPairsBetweenEachKeyframeAndNextNeighbours(pixelsByKeyframe),
            volume = ScanVolume(worldFromObject.toColumnMajor(), floatArrayOf(volumeSize, volumeSize, volumeSize)),
            worldFromObject = worldFromObject,
            worldPoints = worldPoints,
            pointColorsRgb255 = points.map { it.rgb255 },
            trueWorldFromCamera = worldFromCameras,
        )
    }

    private fun boxPoints(): List<ScenePoint> {
        val faceColours = listOf(
            Vec3(0.0, 1.0, 0.0) to intArrayOf(220, 60, 50),
            Vec3(1.0, 0.0, 0.0) to intArrayOf(60, 200, 70),
            Vec3(-1.0, 0.0, 0.0) to intArrayOf(50, 80, 220),
            Vec3(0.0, 0.0, 1.0) to intArrayOf(230, 210, 40),
            Vec3(0.0, 0.0, -1.0) to intArrayOf(200, 60, 200),
        )
        return faceColours.flatMap { (normal, baseColour) ->
            List(config.pointsPerFace) {
                val across = (random.nextDouble() * 2 - 1) * halfBox * 0.95
                val up = random.nextDouble() * config.boxSize * 0.95 + config.boxSize * 0.025
                val position = when {
                    normal.y > 0 -> Vec3(across, config.boxSize, (random.nextDouble() * 2 - 1) * halfBox * 0.95)
                    normal.x != 0.0 -> Vec3(normal.x * halfBox, up, across)
                    else -> Vec3(across, up, normal.z * halfBox)
                }
                val shade = 0.6 + 0.4 * random.nextDouble()
                ScenePoint(position, normal, IntArray(3) { (baseColour[it] * shade).roundToInt() }, isOnBox = true)
            }
        }
    }

    private fun tablePoints(): List<ScenePoint> = List(config.groundPoints) {
        val distance = 0.13 + random.nextDouble() * 0.22
        val angle = random.nextDouble() * 2 * Math.PI
        val grey = 90 + random.nextInt(80)
        ScenePoint(
            Vec3(distance * cos(angle), 0.0, distance * sin(angle)),
            Vec3(0.0, 1.0, 0.0),
            intArrayOf(grey, grey, grey),
            isOnBox = false,
        )
    }

    private fun cameraPoses(): List<RigidTransform> = List(config.keyframes) { k ->
        val progress = if (config.keyframes == 1) 0.5 else k.toDouble() / (config.keyframes - 1)
        val (eye, target) = if (config.rotationOnly) {
            Vec3(0.0, config.cameraHeight, config.radius) to Vec3((progress - 0.5) * 0.12, 0.08, 0.0)
        } else {
            val theta = Math.toRadians((progress - 0.5) * config.arcDegrees)
            Vec3(config.radius * sin(theta), config.cameraHeight, config.radius * cos(theta)) to Vec3(0.0, 0.08, 0.0)
        }
        worldFromObject.afterApplying(objectFromCameraLookingAt(eye, target))
    }

    private fun objectFromCameraLookingAt(eye: Vec3, target: Vec3): RigidTransform {
        val forward = (target - eye).normalized()
        val right = (forward cross Vec3(0.0, 1.0, 0.0)).normalized()
        val down = forward cross right
        return RigidTransform(Mat3.fromColumns(right, down, forward), eye)
    }

    private fun observePoints(worldFromCamera: RigidTransform, points: List<ScenePoint>, worldPoints: List<Vec3>): Map<Int, Pixel> {
        val camera = PosedCamera(intrinsics, worldFromCamera.inverse())
        val pixels = HashMap<Int, Pixel>()
        for ((index, point) in points.withIndex()) {
            if (!isVisible(point, worldPoints[index], camera.centre)) continue
            val pixel = camera.projectOrNullIfBehind(worldPoints[index]) ?: continue
            if (pixel.u < 0 || pixel.v < 0 || pixel.u > config.width - 1 || pixel.v > config.height - 1) continue
            pixels[index] = addNoiseOrOutlier(pixel)
        }
        return pixels
    }

    private fun isVisible(point: ScenePoint, worldPosition: Vec3, cameraCentre: Vec3): Boolean {
        val worldNormal = worldFromObject.rotation * point.objectNormal
        if (worldNormal dot (cameraCentre - worldPosition) <= 0) return false
        // the box is convex, so facing the camera is enough; table points can be hidden behind it
        if (point.isOnBox) return true
        val origin = objectFromWorld.transform(cameraCentre)
        val toPoint = objectFromWorld.transform(worldPosition) - origin
        val hit = rayEntersBoxAt(origin, toPoint) ?: return true
        return hit >= 1.0 - 1e-6
    }

    // slab method; returns the ray parameter where it first enters the box
    private fun rayEntersBoxAt(origin: Vec3, direction: Vec3): Double? {
        val lower = doubleArrayOf(-halfBox, 0.0, -halfBox)
        val upper = doubleArrayOf(halfBox, config.boxSize, halfBox)
        val o = doubleArrayOf(origin.x, origin.y, origin.z)
        val d = doubleArrayOf(direction.x, direction.y, direction.z)
        var entry = Double.NEGATIVE_INFINITY
        var exit = Double.POSITIVE_INFINITY
        for (axis in 0 until 3) {
            if (abs(d[axis]) < 1e-12) {
                if (o[axis] < lower[axis] || o[axis] > upper[axis]) return null
                continue
            }
            val t1 = (lower[axis] - o[axis]) / d[axis]
            val t2 = (upper[axis] - o[axis]) / d[axis]
            entry = maxOf(entry, minOf(t1, t2))
            exit = minOf(exit, maxOf(t1, t2))
            if (entry > exit) return null
        }
        return if (entry > 1e-9) entry else null
    }

    private fun addNoiseOrOutlier(pixel: Pixel): Pixel {
        if (config.outlierFraction > 0 && random.nextDouble() < config.outlierFraction) {
            return Pixel(random.nextDouble() * (config.width - 1), random.nextDouble() * (config.height - 1))
        }
        if (config.pixelNoise <= 0) return pixel
        val u = (pixel.u + random.nextGaussian() * config.pixelNoise).coerceIn(0.0, config.width - 1.0)
        val v = (pixel.v + random.nextGaussian() * config.pixelNoise).coerceIn(0.0, config.height - 1.0)
        return Pixel(u, v)
    }

    private fun keyframeWithPaintedImageArCorePoseAndDepth(k: Int, worldFromCamera: RigidTransform, pixels: Map<Int, Pixel>, points: List<ScenePoint>): Keyframe {
        val rgb = imageWithPaintedPoints(pixels, points)
        return Keyframe(
            id = SyntheticScene.KEYFRAME_ID_OFFSET + k,
            timestampNs = k * 100_000_000L,
            gray = luminance(rgb),
            rgb = rgb,
            intrinsics = intrinsics,
            arWorldFromCamera = arCorePose(worldFromCamera).toColumnMajor(),
            depth = if (config.withDepth) depthFrame(worldFromCamera) else null,
        )
    }

    private fun imageWithPaintedPoints(pixels: Map<Int, Pixel>, points: List<ScenePoint>): ByteArray {
        val rgb = ByteArray(config.width * config.height * 3) { 128.toByte() }
        for ((index, pixel) in pixels) {
            val offset = (pixel.v.roundToInt() * config.width + pixel.u.roundToInt()) * 3
            for (channel in 0 until 3) rgb[offset + channel] = points[index].rgb255[channel].toByte()
        }
        return rgb
    }

    private fun luminance(rgb: ByteArray) = ByteArray(config.width * config.height) { p ->
        val r = rgb[p * 3].toInt() and 0xFF
        val g = rgb[p * 3 + 1].toInt() and 0xFF
        val b = rgb[p * 3 + 2].toInt() and 0xFF
        (0.299 * r + 0.587 * g + 0.114 * b).roundToInt().toByte()
    }

    private fun arCorePose(trueWorldFromCamera: RigidTransform): RigidTransform {
        if (config.arPoseNoiseMetres <= 0) return trueWorldFromCamera
        val noise = Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()) * config.arPoseNoiseMetres
        return RigidTransform(trueWorldFromCamera.rotation, trueWorldFromCamera.translation + noise)
    }

    private fun depthFrame(worldFromCamera: RigidTransform): DepthFrame {
        val depthIntrinsics = depthIntrinsics()
        val depthMm = ShortArray(config.depthWidth * config.depthHeight)
        val confidence = ByteArray(config.depthWidth * config.depthHeight)
        for (v in 0 until config.depthHeight) {
            for (u in 0 until config.depthWidth) {
                val (depthMetres, isBox) = castDepthRay(worldFromCamera, depthIntrinsics, u, v) ?: continue
                val index = v * config.depthWidth + u
                if (random.nextDouble() < config.lowConfidenceFraction) {
                    depthMm[index] = toMillimetres(depthMetres * 0.5)
                    confidence[index] = 40
                } else {
                    depthMm[index] = toMillimetres(depthMetres + random.nextGaussian() * config.depthNoiseMetres)
                    confidence[index] = (if (isBox) 255 else 220).toByte()
                }
            }
        }
        return DepthFrame(depthMm, confidence, depthIntrinsics)
    }

    private fun depthIntrinsics(): Intrinsics {
        val scaleX = config.depthWidth.toDouble() / config.width
        val scaleY = config.depthHeight.toDouble() / config.height
        return Intrinsics(
            (config.focal * scaleX).toFloat(), (config.focal * scaleY).toFloat(),
            (config.width / 2.0 * scaleX).toFloat(), (config.height / 2.0 * scaleY).toFloat(),
            config.depthWidth, config.depthHeight,
        )
    }

    // depth along the camera z axis to the nearest of box and table, and whether it hit the box
    private fun castDepthRay(worldFromCamera: RigidTransform, depthIntrinsics: Intrinsics, u: Int, v: Int): Pair<Double, Boolean>? {
        // a ray with unit camera z, so the ray parameter is the depth
        val cameraDirection = Vec3((u - depthIntrinsics.cx) / depthIntrinsics.fx.toDouble(), (v - depthIntrinsics.cy) / depthIntrinsics.fy.toDouble(), 1.0)
        val objectDirection = objectFromWorld.rotation * (worldFromCamera.rotation * cameraDirection)
        val objectOrigin = objectFromWorld.transform(worldFromCamera.translation)
        val boxHit = rayEntersBoxAt(objectOrigin, objectDirection)
        val tableHit = if (objectDirection.y < -1e-9) -objectOrigin.y / objectDirection.y else null
        val nearest = when {
            boxHit != null && (tableHit == null || boxHit <= tableHit) -> boxHit to true
            tableHit != null -> tableHit to false
            else -> return null
        }
        return nearest.takeIf { it.first <= MAX_DEPTH_METRES }
    }

    private fun toMillimetres(metres: Double): Short = (metres * 1000).roundToInt().coerceIn(1, 65535).toShort()

    private fun verifiedPairsBetweenEachKeyframeAndNextNeighbours(pixelsByKeyframe: List<Map<Int, Pixel>>): List<VerifiedPair> {
        val pairs = ArrayList<VerifiedPair>()
        for (i in pixelsByKeyframe.indices) {
            for (j in i + 1..minOf(pixelsByKeyframe.size - 1, i + config.neighbourPairs)) {
                val sharedPoints = pixelsByKeyframe[i].keys.intersect(pixelsByKeyframe[j].keys).sorted()
                if (sharedPoints.size < MIN_SHARED_POINTS) continue
                pairs += VerifiedPair(
                    keyframeA = SyntheticScene.KEYFRAME_ID_OFFSET + i,
                    keyframeB = SyntheticScene.KEYFRAME_ID_OFFSET + j,
                    pixelsA = packedUv(sharedPoints.map { pixelsByKeyframe[i].getValue(it) }),
                    pixelsB = packedUv(sharedPoints.map { pixelsByKeyframe[j].getValue(it) }),
                    trackIds = sharedPoints.toIntArray(),
                )
            }
        }
        return pairs
    }

    private fun packedUv(pixels: List<Pixel>) = FloatArray(pixels.size * 2) { i ->
        if (i % 2 == 0) pixels[i / 2].u.toFloat() else pixels[i / 2].v.toFloat()
    }

    private companion object {
        const val MAX_DEPTH_METRES = 8.0
        const val MIN_SHARED_POINTS = 8
    }
}
