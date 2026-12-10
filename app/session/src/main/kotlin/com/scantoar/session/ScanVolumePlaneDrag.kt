package com.scantoar.session

import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import kotlin.math.abs

internal class ScanVolumePlaneDrag private constructor(private val grabbedPointInAnchor: FloatArray) {
    private var anchorFromPreviewBox: Pose? = null

    fun previewPose(worldFromAnchor: Pose): Pose? = anchorFromPreviewBox?.let(worldFromAnchor::compose)

    fun updatePreview(frame: Frame, plane: Plane, pointer: ScanVolumeScreenPoint, worldFromAnchor: Pose) {
        val worldFromPlane = plane.centerPose
        val pointerOnPlane = screenPointOnPlane(frame, pointer, worldFromPlane) ?: return
        val planeFromAnchor = worldFromPlane.inverse().compose(worldFromAnchor)
        val grabOffsetInPlane = planeFromAnchor.rotateVector(grabbedPointInAnchor)
        val boxOriginOnPlane = floatArrayOf(
            pointerOnPlane[0] - grabOffsetInPlane[0],
            0f,
            pointerOnPlane[2] - grabOffsetInPlane[2],
        )
        val worldFromPreviewBox = Pose(
            worldFromPlane.transformPoint(boxOriginOnPlane),
            worldFromAnchor.rotationQuaternion,
        )
        if (plane.isPoseInPolygon(worldFromPreviewBox)) {
            // Store the preview relative to the live anchor so ARCore can keep refining its world pose.
            anchorFromPreviewBox = worldFromAnchor.inverse().compose(worldFromPreviewBox)
        }
    }

    companion object {
        fun begin(
            frame: Frame,
            plane: Plane,
            holdPoint: ScanVolumeScreenPoint,
            worldFromAnchor: Pose,
        ): ScanVolumePlaneDrag? {
            val worldFromPlane = plane.centerPose
            val grabbedPointOnPlane = screenPointOnPlane(frame, holdPoint, worldFromPlane) ?: return null
            val anchorFromPlane = worldFromAnchor.inverse().compose(worldFromPlane)
            return ScanVolumePlaneDrag(anchorFromPlane.transformPoint(grabbedPointOnPlane))
        }

        private fun screenPointOnPlane(frame: Frame, point: ScanVolumeScreenPoint, worldFromPlane: Pose): FloatArray? {
            val imagePoint = FloatArray(2)
            frame.transformCoordinates2d(
                Coordinates2d.VIEW, floatArrayOf(point.xPixels, point.yPixels),
                Coordinates2d.IMAGE_PIXELS, imagePoint,
            )
            val camera = frame.camera
            val (fx, fy) = camera.imageIntrinsics.focalLength
            val (cx, cy) = camera.imageIntrinsics.principalPoint
            // The camera pose uses OpenGL axes. Image Y points down and the camera looks along -Z.
            val cameraRay = floatArrayOf((imagePoint[0] - cx) / fx, -(imagePoint[1] - cy) / fy, -1f)
            val planeFromCamera = worldFromPlane.inverse().compose(camera.pose)
            val rayInPlane = planeFromCamera.rotateVector(cameraRay)
            val rayHeight = rayInPlane[1]
            if (abs(rayHeight) < 1e-5f) return null
            val distanceAlongRay = -planeFromCamera.ty() / rayHeight
            if (distanceAlongRay <= 0f || !distanceAlongRay.isFinite()) return null
            return floatArrayOf(
                planeFromCamera.tx() + distanceAlongRay * rayInPlane[0],
                0f,
                planeFromCamera.tz() + distanceAlongRay * rayInPlane[2],
            )
        }
    }
}
