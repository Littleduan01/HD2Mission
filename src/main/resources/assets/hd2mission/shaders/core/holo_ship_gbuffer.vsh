#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec3 viewNormal;
out float viewDepth;
out float bowFrac;

void main() {
    vec4 vPos = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * vPos;
    viewNormal = normalize(mat3(ModelViewMat) * Normal);
    // Map orthographic view Z (-220..+220) cleanly into [0.06, 0.98] for sharp depth edge detection.
    viewDepth = clamp((vPos.z + 210.0) / 420.0, 0.06, 0.98);
    // SS Liberty spans X in [-126, +126] (stern=-126, bow=+126).
    bowFrac = clamp((Position.x + 126.0) / 252.0, 0.0, 1.0);
}
