package com.scantoar.session

import android.opengl.GLES20 as Gl
import android.opengl.GLSurfaceView
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** [onFrame] runs on the GL thread and must consume the frame before the next ARCore update. */
internal class ArCameraRenderer(
    private val sessionController: ArSessionController,
    private val displayRotation: () -> Int,
    private val onFrame: (Frame) -> Unit,
    private val onCameraUnavailable: (CameraNotAvailableException) -> Unit,
) : GLSurfaceView.Renderer {
    private val cameraBackground = CameraBackgroundRenderer()
    private var viewportWidth = 0
    private var viewportHeight = 0
    private var appliedDisplayRotation: Int? = null
    private var sessionWithBoundTexture: Session? = null
    private var cameraUpdateFailed = false

    fun resetForResume() {
        sessionWithBoundTexture = null
        appliedDisplayRotation = null
        cameraUpdateFailed = false
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        Gl.glClearColor(0f, 0f, 0f, 1f)
        cameraBackground.initialize()
        sessionWithBoundTexture = null
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        Gl.glViewport(0, 0, width, height)
        viewportWidth = width
        viewportHeight = height
        appliedDisplayRotation = null
    }

    override fun onDrawFrame(gl: GL10?) {
        Gl.glClear(Gl.GL_COLOR_BUFFER_BIT or Gl.GL_DEPTH_BUFFER_BIT)

        val session = sessionController.runningSession ?: return
        if (cameraUpdateFailed || viewportWidth == 0 || viewportHeight == 0) return

        if (sessionWithBoundTexture !== session) {
            session.setCameraTextureName(cameraBackground.cameraTextureId)
            sessionWithBoundTexture = session
        }

        val rotation = displayRotation()
        if (rotation != appliedDisplayRotation) {
            session.setDisplayGeometry(rotation, viewportWidth, viewportHeight)
            appliedDisplayRotation = rotation
        }

        val frame = try {
            session.update()
        } catch (exception: CameraNotAvailableException) {
            cameraUpdateFailed = true
            onCameraUnavailable(exception)
            return
        }

        if (frame.timestamp == 0L) return
        cameraBackground.draw(frame)
        onFrame(frame)
    }
}
