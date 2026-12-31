#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec2 atlasUV;
out vec4 vertexColor;
out vec3 normalView;
out vec3 surfaceView;

void main() {
    vec4 pos = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * pos;
    atlasUV = UV0;
    vertexColor = Color;
    // Uniform world scale or the vertically flipped, uniform screen pose.
    normalView = mat3(ModelViewMat) * Position;
    surfaceView = pos.xyz;
}
