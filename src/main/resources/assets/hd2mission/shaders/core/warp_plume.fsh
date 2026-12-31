#version 150

uniform vec4 PlumeParams; // x=timeSec, y=compression(0..1), z=emissivePass(0/1), w=layerKind(0=plume,1=wake)

in vec2 plumeUV;
in vec4 vertexColor;

out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

void main() {
    float t = PlumeParams.x;
    float comp = PlumeParams.y;
    bool emissive = PlumeParams.z > 0.5;
    float u = plumeUV.x;
    float v = plumeUV.y; // 0 = engine nozzle mouth, 1 = exhaust tip

    if (PlumeParams.w > 0.5) {
        // Short-lived FTL slipstream wake trail.
        float crossProfile = exp(-pow((u - 0.5) * 4.5, 2.0));
        float tailFade = pow(1.0 - v, 1.65) * smoothstep(0.0, 0.06, v);
        float streak = 0.65 + 0.35 * vnoise(vec2(u * 12.0, v * 16.0 - t * 28.0));
        float intensity = crossProfile * tailFade * streak * vertexColor.a;
        vec3 col = mix(vec3(0.28, 0.76, 1.00), vec3(0.92, 0.98, 1.00), crossProfile * (1.0 - v * 0.5));
        fragColor = vec4(col * intensity * (emissive ? 1.35 : 1.05), clamp(intensity, 0.0, 1.0));
        return;
    }

    // Multi-layered volumetric thruster exhaust with axial plasma flow noise & Mach shock diamonds.
    float flow1 = vnoise(vec2(u * 8.0, v * 7.5 - t * (14.0 + 18.0 * comp)));
    float flow2 = vnoise(vec2(u * 16.0 + 3.1, v * 15.0 - t * (22.0 + 26.0 * comp)));
    float turb = 0.62 + 0.28 * flow1 + 0.18 * flow2;

    float axial = pow(max(0.0, 1.0 - v), 1.35 + 0.65 * comp);
    // Mach shock rings along the thruster axis.
    float mach = 1.0 + 0.34 * pow(max(0.0, sin(v * 22.0 - t * 18.0)), 4.0) * (1.0 - v);
    float nozzleCore = exp(-v * (4.5 + 3.2 * comp));

    vec3 outerCol = vertexColor.rgb;
    vec3 coreCol = vec3(0.95, 0.99, 1.00);
    vec3 plasma = mix(outerCol, coreCol, clamp(nozzleCore * (0.65 + 0.55 * comp), 0.0, 1.0));

    float alpha = clamp((axial * turb * mach + nozzleCore * 0.75) * vertexColor.a, 0.0, 1.0);
    float gain = (emissive ? 1.45 : 1.15) * (0.85 + 0.75 * comp);
    fragColor = vec4(plasma * alpha * gain, alpha);
}
