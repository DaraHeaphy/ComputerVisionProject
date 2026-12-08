#version 300 es
// Fragment shader: runs once for every screen pixel covered by a point's square.
precision mediump float; // medium precision is plenty for colours and is faster on phones

in vec3 v_Color;
out vec4 o_FragColor;

void main() {
    // Make points round instead of square. gl_PointCoord runs from (0,0) to (1,1)
    // across the square, so c is the offset from its centre. dot(c, c) is the squared
    // distance from the centre; a circle of radius 0.5 has squared radius 0.25.
    // Pixels outside that circle are thrown away ("discard").
    vec2 c = gl_PointCoord - vec2(0.5);
    if (dot(c, c) > 0.25) {
        discard;
    }
    o_FragColor = vec4(v_Color, 1.0);
}
