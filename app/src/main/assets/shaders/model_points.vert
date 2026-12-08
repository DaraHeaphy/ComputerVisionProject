#version 300 es
// Vertex shader for the coloured point cloud (N3). The GPU runs main() once per point.
//
// uniform = the same value for every point (set from Kotlin with shader.setMat4/setFloat).
// in      = a per-point value read from a vertex buffer. The location numbers match the
//           order of the buffers given to the Mesh: 0 = position, 1 = colour.
// out     = passed on to the fragment shader.
uniform mat4 u_ModelViewProjection;
uniform float u_PointSize;

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec3 a_Color;

out vec3 v_Color;

void main() {
    v_Color = a_Color;
    // The 1.0 makes (x, y, z) a "homogeneous" point so the 4x4 matrix can also translate it.
    gl_Position = u_ModelViewProjection * vec4(a_Position, 1.0);
    gl_PointSize = u_PointSize; // size of the square drawn for this point, in screen pixels
}
