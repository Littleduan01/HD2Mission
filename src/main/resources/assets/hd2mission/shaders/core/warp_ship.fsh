#version 150

uniform sampler2D Sampler0; // ss_liberty.png
uniform vec3 SunDirView;    // Normalized sun direction in camera view space
uniform vec3 PlanetUpView;  // Normalized vector pointing AWAY from planet in camera view space
uniform vec4 BounceColor;   // rgb = planet atmosphere bounce tint, a = bounce intensity
uniform vec4 WarpFx;        // x=sweepPos(-1..1), y=sweepStrength, z=engineBackGlow, w=emissivePass(0/1)

in vec2 texCoord;
in vec4 vertexColor;
in vec3 viewPos;
in vec3 viewNormal;
in float hullXNorm;

out vec4 fragColor;

void main() {
    vec4 tex = texture(Sampler0, texCoord);
    if (tex.a < 0.1) discard;

    vec3 N = normalize(viewNormal);
    vec3 V = normalize(-viewPos);
    vec3 L = normalize(SunDirView);
    vec3 H = normalize(L + V);

    // Directional solar key light + metallic specular on steel armor plating.
    float ndotl = max(0.0, dot(N, L));
    float spec = pow(max(0.0, dot(N, H)), 26.0) * (0.28 + 0.35 * dot(tex.rgb, vec3(0.33)));

    // Origin/destination planet atmospheric reflection glowing along the ventral hull belly!
    float belly = smoothstep(-0.18, 0.85, dot(N, -normalize(PlanetUpView)));
    vec3 planetBounce = BounceColor.rgb * (belly * BounceColor.a);

    // Subtle cool space rim so armored silhouette reads clearly even against deep black space.
    float rim = pow(1.0 - max(0.0, dot(N, V)), 3.2);
    vec3 rimLight = mix(vec3(0.26, 0.42, 0.62), BounceColor.rgb, 0.55) * rim * 0.42;

    // Engine bay back-spill near the stern (hullXNorm < -0.74).
    float sternMask = smoothstep(-0.70, -0.98, hullXNorm);
    vec3 engineSpill = vec3(0.32, 0.78, 1.00) * (sternMask * WarpFx.z * 0.75);

    // Arrival glancing light sweep racing bow-to-stern across hull plates!
    float sweepBand = exp(-pow((hullXNorm - WarpFx.x) * 7.5, 2.0)) * WarpFx.y;
    float sweepAngle = 0.35 + 0.65 * pow(1.0 - abs(dot(N, V)), 1.4);
    vec3 sweepLight = mix(vec3(0.68, 0.94, 1.00), vec3(1.0, 0.96, 0.86), 0.45) * (sweepBand * sweepAngle * 1.45);

    // Detect tiny illuminated bridge/running lights baked bright in ss_liberty.png.
    float brightPixel = smoothstep(0.84, 0.97, max(tex.r, max(tex.g, tex.b)));

    if (WarpFx.w > 0.5) {
        // SelectiveBloom emissive mask: ONLY glancing arrival sweep, engine spill, and bright lights.
        vec3 em = sweepLight * 0.95 + engineSpill * 0.85 + tex.rgb * brightPixel * 0.35;
        fragColor = vec4(clamp(em, 0.0, 1.5), 1.0);
        return;
    }

    vec3 ambient = vec3(0.08, 0.10, 0.14);
    vec3 albedo = tex.rgb * mix(vec3(1.0), vertexColor.rgb, 0.35);
    vec3 lit = albedo * (ambient + vec3(1.12, 1.08, 1.02) * ndotl + planetBounce)
             + vec3(0.92, 0.96, 1.00) * spec
             + rimLight
             + engineSpill
             + sweepLight;

    fragColor = vec4(clamp(lit, 0.0, 1.0), 1.0);
}
