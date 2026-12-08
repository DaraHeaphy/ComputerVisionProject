#version 300 es
// Scan-volume wireframe (N4). Only positions: every line has the same colour,
// which the fragment shader takes from the u_Color uniform.
uniform mat4 u_ModelViewProjection;
layout(location = 0) in vec3 a_Position;

void main() {
    gl_Position = u_ModelViewProjection * vec4(a_Position, 1.0);
}
