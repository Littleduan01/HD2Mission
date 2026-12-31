#version 150

uniform sampler2D Sampler0;
uniform mat4 ProjMat;
uniform vec4 ColorModulator;

in vec2 atlasUV;
in vec4 vertexColor;
in vec3 normalView;
in vec3 surfaceView;
out vec4 fragColor;

void main() {
    vec3 n = normalize(normalView);
    vec3 eye = (ProjMat[3][3] > 0.5) ? vec3(0.0, 0.0, 1.0) : normalize(-surfaceView);
    vec3 sun = vec3(-0.48, 0.63 * sign(ProjMat[1][1]), 0.61);
    float daylight = max(0.0, dot(n, sun));
    float edge = 1.0 - clamp(dot(n, eye), 0.0, 1.0);
    vec4 pixel = texture(Sampler0, atlasUV);
    vec3 albedo = pixel.rgb * min(1.0, 0.38 + 0.78 * daylight);
    vec3 lit = mix(albedo, vec3(0.57, 0.94, 1.00), 0.74 * edge * edge * edge);
    fragColor = vec4(lit, pixel.a) * vertexColor * ColorModulator;
}
