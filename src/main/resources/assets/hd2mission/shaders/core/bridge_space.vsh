#version 150

in vec3 Position;
in vec2 UV0;

out vec2 screenUV;

void main() {
    // Place backdrop quad at NDC far plane (z=1.0) so GL_LEQUAL Early-Z
    // rejects occluded bridge floor/wall pixels before running the fragment shader.
    gl_Position = vec4(Position.xy, 1.0, 1.0);
    screenUV = UV0;
}
