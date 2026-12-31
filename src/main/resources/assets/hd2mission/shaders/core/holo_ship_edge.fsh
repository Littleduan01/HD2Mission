#version 150

uniform sampler2D Sampler0; // Off-screen G-buffer: RGB=viewNormal*0.5+0.5, A=linearDepth (0=empty)
uniform vec2 TexelSize;
uniform vec4 HoloParams;    // x=timeSec, y=opacity, z=emissivePass(0/1), w=scanActive(0/1)

in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec4 c = texture(Sampler0, texCoord);
    vec4 l = texture(Sampler0, texCoord + vec2(-TexelSize.x, 0.0));
    vec4 r = texture(Sampler0, texCoord + vec2( TexelSize.x, 0.0));
    vec4 u = texture(Sampler0, texCoord + vec2(0.0,  TexelSize.y));
    vec4 d = texture(Sampler0, texCoord + vec2(0.0, -TexelSize.y));
    vec4 ul = texture(Sampler0, texCoord + vec2(-TexelSize.x,  TexelSize.y));
    vec4 ur = texture(Sampler0, texCoord + vec2( TexelSize.x,  TexelSize.y));
    vec4 dl = texture(Sampler0, texCoord + vec2(-TexelSize.x, -TexelSize.y));
    vec4 dr = texture(Sampler0, texCoord + vec2( TexelSize.x, -TexelSize.y));

    bool inside = c.a > 0.01;
    // Outer silhouette edge: draw crisp 1px outer contour & internal depth discontinuities.
    float maxNbrA = max(max(max(l.a, r.a), max(u.a, d.a)), max(max(ul.a, ur.a), max(dl.a, dr.a)));
    float minNbrA = min(min(min(l.a, r.a), min(u.a, d.a)), min(min(ul.a, ur.a), min(dl.a, dr.a)));

    float silEdge = 0.0;
    if (inside && minNbrA < 0.01) {
        silEdge = 1.0;
    } else if (!inside && maxNbrA > 0.01) {
        silEdge = 0.72;
    }

    // Depth occlusion step (e.g., bridge tower over hull deck, wing silhouette over rear engine pod).
    float depthStep = 0.0;
    if (inside) {
        float dMax = max(max(abs(c.a - l.a), abs(c.a - r.a)), max(abs(c.a - u.a), abs(c.a - d.a)));
        depthStep = smoothstep(0.024, 0.068, dMax);
    }

    // Key armor crease lines only (dihedral angle > ~35 deg), completely suppressing coplanar triangle edges.
    float crease = 0.0;
    if (inside && l.a > 0.01 && r.a > 0.01 && u.a > 0.01 && d.a > 0.01) {
        vec3 nc = normalize(c.rgb * 2.0 - 1.0);
        float diffL = 1.0 - dot(nc, normalize(l.rgb * 2.0 - 1.0));
        float diffR = 1.0 - dot(nc, normalize(r.rgb * 2.0 - 1.0));
        float diffU = 1.0 - dot(nc, normalize(u.rgb * 2.0 - 1.0));
        float diffD = 1.0 - dot(nc, normalize(d.rgb * 2.0 - 1.0));
        float maxDiff = max(max(diffL, diffR), max(diffU, diffD));
        crease = smoothstep(0.24, 0.56, maxDiff) * 0.78;
    }

    float line = max(silEdge, max(depthStep * 0.95, crease));
    float scanLine = 0.84 + 0.16 * sin(texCoord.y * 190.0 - HoloParams.x * 9.0);
    float pulse = 0.92 + 0.08 * sin(HoloParams.x * 4.8);

    // Interior remains transparent (only ultra-subtle hologram scan grid if desired; zero solid fill).
    float interiorGrid = inside && HoloParams.z < 0.5
            ? smoothstep(0.92, 1.0, abs(sin(texCoord.y * 140.0 - HoloParams.x * 6.0))) * 0.08
            : 0.0;

    float alpha = clamp(line * scanLine * pulse + interiorGrid, 0.0, 1.0) * HoloParams.y;
    if (alpha < 0.015) discard;

    // Bright cyan-white outer silhouette, subtle gold-cyan accent on scan construction & key ridges.
    vec3 edgeColor = mix(vec3(0.32, 0.92, 1.00), vec3(1.00, 0.94, 0.68), clamp(silEdge * 0.45 + HoloParams.w * 0.45, 0.0, 1.0));
    if (HoloParams.z > 0.5) {
        // Emissive mask for SelectiveBloom: only crisp edges glow.
        fragColor = vec4(edgeColor * line * HoloParams.y * 1.15, clamp(line * HoloParams.y, 0.0, 1.0));
    } else {
        fragColor = vec4(edgeColor * (0.95 + 0.25 * silEdge), alpha);
    }
}
