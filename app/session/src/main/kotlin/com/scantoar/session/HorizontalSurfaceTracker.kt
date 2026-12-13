package com.scantoar.session

import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.TrackingState

/** Call from the GL thread with the current ARCore frame, including after tracking resumes. */
internal class HorizontalSurfaceTracker {
    private val knownUpwardFacingPlanes = mutableSetOf<Plane>()

    /** True if the camera is tracking and at least one upward-facing horizontal plane, such as a table, is currently tracked. */
    fun hasTrackedSurface(frame: Frame, cameraTrackingState: TrackingState): Boolean {
        for (plane in frame.getUpdatedTrackables(Plane::class.java)) {
            if (plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING) {
                knownUpwardFacingPlanes.add(plane.subsumedBy ?: plane)
            }
        }
        knownUpwardFacingPlanes.removeAll { it.trackingState == TrackingState.STOPPED || it.subsumedBy != null }
        return cameraTrackingState == TrackingState.TRACKING &&
            knownUpwardFacingPlanes.any { it.trackingState == TrackingState.TRACKING }
    }
}
