#version 150

uniform float ScanReveal;

in vec3 viewNormal;
in float viewDepth;
in float bowFrac;

out vec4 fragColor;

void main() {
    // Progressive stern-to-bow scanline construction.
    if (bowFrac > ScanReveal) discard;
    vec3 n = normalize(viewNormal) * 0.5 + 0.5;
    fragColor = vec4(n, viewDepth);
}
