#version 300 es
// Paints every pixel of every line with one colour (cyan, or green while scanning).
precision mediump float;

uniform vec4 u_Color;
out vec4 o_FragColor;

void main() {
    o_FragColor = u_Color;
}
