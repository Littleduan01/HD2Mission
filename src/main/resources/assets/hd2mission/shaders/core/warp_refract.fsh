#version 150

uniform sampler2D Sampler0; // Off-screen scene copy (space + planet + ship + plumes + SelectiveBloom)
uniform vec4 WaveCenter;    // xy=screen UV (0..1), z=aspect, w=timeSec
uniform vec4 WaveParams;    // x=ringRadius, y=ringWidth, z=refractStrength(+out/-in), w=chromaticDispersion
uniform vec4 StreakParams;  // xy=screen streak dir, z=streakStrength, w=heatStrength
uniform vec4 HeatCenter;    // xy=stern engine screen UV, z=heatRadius, w=ringGlow

in vec2 texCoord;
out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(234.34, 435.345));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float noise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + vec2(1.0, 0.0)), f.x),
        mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), f.x),
        f.y
    );
}

void main() {
    vec2 uv = texCoord;
    float aspect = max(0.25, WaveCenter.z);
    float timeSec = WaveCenter.w;

    vec2 delta = uv - WaveCenter.xy;
    vec2 aspectDelta = vec2(delta.x * aspect, delta.y);
    float dist = length(aspectDelta);
    vec2 radial = dist > 1e-4 ? (aspectDelta / dist) : vec2(1.0, 0.0);
    vec2 radialUV = vec2(radial.x / aspect, radial.y);

    // 1. Spatial compression / expansion wavefront displacement field.
    float r = WaveParams.x;
    float w = max(0.008, WaveParams.y);
    float ringBand = exp(-pow((dist - r) / w, 2.0));
    // Secondary faint trailing harmonic ripple behind the primary wavefront.
    float ripple2 = exp(-pow((dist - max(0.0, r - w * 1.55)) / (w * 0.72), 2.0)) * 0.35;
    float waveProfile = ringBand + ripple2;
    // Signed derivative profile produces true gravitational-lens refraction bending across the ring.
    float bend = sin(clamp((dist - r) / (w * 1.45), -1.0, 1.0) * 3.14159265) * ringBand + ripple2 * 0.45;
    vec2 disp = radialUV * (bend * WaveParams.z);

    // 2. Local thruster heat turbulence strictly behind the stern nozzles.
    if (StreakParams.w > 0.001) {
        vec2 hDelta = uv - HeatCenter.xy;
        vec2 hAspect = vec2(hDelta.x * aspect, hDelta.y);
        float hDist = length(hAspect);
        float hMask = exp(-pow(hDist / max(0.02, HeatCenter.z), 2.0));
        if (hMask > 0.01) {
            float nA = noise2(uv * 38.0 + vec2(timeSec * 14.0, -timeSec * 8.0)) - 0.5;
            float nB = noise2(uv * 54.0 + vec2(-timeSec * 11.0, timeSec * 16.0)) - 0.5;
            disp += vec2(nA, nB) * (0.014 * StreakParams.w * hMask);
        }
    }

    vec2 sampleUV = clamp(uv + disp, vec2(0.001), vec2(0.999));

    // Chromatic dispersion localized strictly to the spacetime wavefront ring.
    vec3 color;
    float chroma = WaveParams.w * waveProfile;
    if (chroma > 0.0002) {
        vec2 cOff = radialUV * chroma;
        color.r = texture(Sampler0, clamp(sampleUV + cOff, vec2(0.001), vec2(0.999))).r;
        color.g = texture(Sampler0, sampleUV).g;
        color.b = texture(Sampler0, clamp(sampleUV - cOff, vec2(0.001), vec2(0.999))).b;
    } else {
        color = texture(Sampler0, sampleUV).rgb;
    }

    // 3. Directional relativistic starlight stretching along departure vector (never white-flashes the frame!).
    if (StreakParams.z > 0.005) {
        vec2 sDir = StreakParams.xy;
        float sAmt = StreakParams.z;
        vec3 streakAcc = vec3(0.0);
        for (int i = 1; i <= 7; i++) {
            float f = float(i) / 7.0;
            vec2 off = sDir * (f * 0.068 * sAmt);
            vec3 tapA = texture(Sampler0, clamp(sampleUV - off, vec2(0.001), vec2(0.999))).rgb;
            vec3 tapB = texture(Sampler0, clamp(sampleUV + off * 0.45, vec2(0.001), vec2(0.999))).rgb;
            // Weight strongly toward high-luminance stars & plasma so dark space & planet stay rich.
            float lumA = max(tapA.r, max(tapA.g, tapA.b));
            float lumB = max(tapB.r, max(tapB.g, tapB.b));
            float wA = smoothstep(0.32, 0.92, lumA) * (1.0 - f * 0.55);
            float wB = smoothstep(0.38, 0.92, lumB) * (1.0 - f * 0.65);
            streakAcc += tapA * wA * 0.24 + tapB * wB * 0.14;
        }
        color += streakAcc * (sAmt * 0.72);
    }

    // Subtle razor-thin caustic shimmer strictly on the gravitational wavefront rim (zero milky fog ring).
    if (HeatCenter.w > 0.001 && waveProfile > 0.02) {
        float thinRim = pow(ringBand, 3.0);
        float shimmer = 0.78 + 0.22 * noise2(aspectDelta * 22.0 + vec2(timeSec * 4.5, -timeSec * 3.2));
        vec3 caustic = mix(vec3(0.36, 0.82, 1.00), vec3(0.92, 0.98, 1.00), thinRim);
        color += caustic * (thinRim * HeatCenter.w * shimmer * 0.28);
    }

    fragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
