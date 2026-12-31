#version 150

uniform sampler2D Sampler0; // Planet equirectangular surface texture
uniform sampler2D Sampler1; // Seamless 256x256 procedural cloud texture (atmosphere.png)

uniform mat4 InvProjMat;
uniform mat4 CamToPlanet;   // Upper 3x3 rotates camera view ray -> planet body frame
uniform vec3 CamPosPlanet;  // Virtual camera position in planet body frame (planet centered at 0, R=1)
uniform vec3 SunDirPlanet;  // Normalized sun direction in planet body frame
uniform vec4 TimeParams;    // x=timeSec, y=cloudDrift, z=lowQuality(0/1), w=passMode(0=color,1=emissive)
uniform vec4 AtmoColor;     // rgb=primary scatter tint, a=density/intensity
uniform vec4 TwilightColor; // rgb=terminator/twilight scatter tint, a=atmoRadius (e.g. 1.068)
uniform vec4 CloudColor;    // rgb=cloud tint, a=cloudOpacity
uniform vec4 SurfaceParams; // x=lavaEmissive, y=oceanSpec, z=cloudRadius(1.015), w=detailAmp

in vec2 screenUV;
out vec4 fragColor;

const float PI = 3.14159265359;
const float TAU = 6.28318530718;

float hash31(vec3 p) {
    p = fract(p * vec3(443.8975, 397.2973, 491.1871));
    p += dot(p.zxy, p.yxz + 19.19);
    return fract((p.x + p.y) * p.z);
}

vec3 hash33(vec3 p) {
    p = fract(p * vec3(443.897, 441.423, 437.195));
    p += dot(p, p.yxz + 19.19);
    return fract((p.xxy + p.yxx) * p.zyx);
}

float noise3(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float n000 = hash31(i + vec3(0.0, 0.0, 0.0));
    float n100 = hash31(i + vec3(1.0, 0.0, 0.0));
    float n010 = hash31(i + vec3(0.0, 1.0, 0.0));
    float n110 = hash31(i + vec3(1.0, 1.0, 0.0));
    float n001 = hash31(i + vec3(0.0, 0.0, 1.0));
    float n101 = hash31(i + vec3(1.0, 0.0, 1.0));
    float n011 = hash31(i + vec3(0.0, 1.0, 1.0));
    float n111 = hash31(i + vec3(1.0, 1.0, 1.0));
    float nx00 = mix(n000, n100, f.x);
    float nx10 = mix(n010, n110, f.x);
    float nx01 = mix(n001, n101, f.x);
    float nx11 = mix(n011, n111, f.x);
    float nxy0 = mix(nx00, nx10, f.y);
    float nxy1 = mix(nx01, nx11, f.y);
    return mix(nxy0, nxy1, f.z);
}

float fbm3(vec3 p, bool low) {
    float v = 0.0;
    float a = 0.5;
    v += a * noise3(p); p *= 2.07; a *= 0.5;
    v += a * noise3(p + vec3(13.7, -7.1, 4.3)); p *= 2.03; a *= 0.5;
    if (!low) {
        v += a * noise3(p + vec3(-5.2, 11.4, -9.8)); p *= 2.05; a *= 0.5;
        v += a * noise3(p + vec3(21.1, 3.3, 17.5));
    }
    return v;
}

vec2 sphereUV(vec3 n) {
    float u = atan(n.x, n.z) / TAU + 0.5;
    float v = 0.5 - asin(clamp(n.y, -1.0, 1.0)) / PI;
    return vec2(u, v);
}

vec2 raySphere(vec3 ro, vec3 rd, float r) {
    float b = dot(ro, rd);
    float c = dot(ro, ro) - r * r;
    float disc = b * b - c;
    if (disc < 0.0) return vec2(-1.0);
    float s = sqrt(disc);
    return vec2(-b - s, -b + s);
}

// Multi-tier directional starfield on a 3D cell lattice (zero seam, zero screen lock).
vec3 starLayer(vec3 dir, float scale, float density, float brightness) {
    vec3 p = dir * scale;
    vec3 cell = floor(p);
    vec3 f = fract(p) - 0.5;
    vec3 rnd = hash33(cell);
    if (rnd.x < density) return vec3(0.0);
    vec3 offset = (rnd - 0.5) * 0.68;
    float d = length(f - offset);
    float core = smoothstep(0.18, 0.015, d);
    float halo = exp(-d * 10.5) * 0.25;
    float mag = pow(fract(rnd.y * 17.3), 2.2);
    // Physically plausible star color temperature (blue-white to warm gold).
    vec3 tint = mix(vec3(0.72, 0.86, 1.0), vec3(1.0, 0.87, 0.70), rnd.z);
    return tint * (core + halo) * (0.28 + 0.72 * mag) * brightness;
}

vec3 spaceBackground(vec3 dir, vec3 sunDir, bool low, bool emissive) {
    vec3 col = emissive ? vec3(0.0) : vec3(0.008, 0.013, 0.025);
    if (!emissive) {
        // Low-luminance galactic dust lane & sparse nebula clouds.
        float bandPlane = abs(dot(dir, normalize(vec3(0.32, 0.84, -0.44))));
        float band = exp(-bandPlane * bandPlane * 14.0);
        float neb = fbm3(dir * 2.6 + vec3(1.4, -2.1, 0.7), low);
        float neb2 = low ? 0.5 : noise3(dir * 6.5 - vec3(4.2, 1.8, 3.1));
        vec3 dustCol = mix(vec3(0.018, 0.036, 0.068), vec3(0.052, 0.036, 0.068), neb2);
        col += dustCol * band * smoothstep(0.28, 0.82, neb) * 0.85;
        col += vec3(0.014, 0.028, 0.048) * smoothstep(0.55, 0.92, neb) * 0.35;
    }

    // Layered star magnitudes.
    vec3 stars = starLayer(dir, 145.0, 0.945, 1.45);
    if (!low) {
        stars += starLayer(dir, 260.0, 0.915, 0.78);
        stars += starLayer(dir, 420.0, 0.885, 0.36);
    } else {
        stars += starLayer(dir, 220.0, 0.935, 0.58);
    }

    // Distant sun glare in unified space.
    float sunDot = max(0.0, dot(dir, sunDir));
    vec3 sunGlare = vec3(1.0, 0.95, 0.86) * pow(sunDot, 220.0) * 1.4
                  + vec3(0.95, 0.78, 0.55) * pow(sunDot, 26.0) * 0.16;

    if (emissive) {
        return max(vec3(0.0), stars - vec3(0.65)) * 0.85 + sunGlare * 0.85;
    }
    return col + stars + sunGlare;
}

// Dual-layer flowing cloud field sampled on the outer cloud sphere.
float sampleClouds(vec3 nCloud, float drift, bool low) {
    vec2 uv1 = sphereUV(nCloud);
    vec2 uvA = vec2(fract(uv1.x * 2.2 + drift * 0.012), clamp(uv1.y * 2.0, 0.002, 0.998));
    float cA = texture(Sampler1, uvA).a;
    if (low) {
        float w = noise3(nCloud * 4.5 + vec3(drift * 0.04, 0.0, -drift * 0.03));
        return smoothstep(0.32, 0.82, cA * 0.72 + w * 0.42);
    }
    vec2 uvB = vec2(fract(uv1.x * 4.2 - drift * 0.022 + 0.37), clamp(uv1.y * 3.4 + 0.13, 0.002, 0.998));
    float cB = texture(Sampler1, uvB).a;
    float curl = fbm3(nCloud * 6.0 + vec3(drift * 0.04, drift * 0.014, -drift * 0.03), false);
    float wisps = noise3(nCloud * 18.0 + vec3(-drift * 0.07, 2.3, drift * 0.06));
    float field = cA * 0.52 + cB * 0.30 + curl * 0.40 + wisps * 0.20;
    // Slightly thin out poles to avoid pinch artifacts.
    float polarFade = 1.0 - 0.35 * smoothstep(0.84, 0.99, abs(nCloud.y));
    return smoothstep(0.42, 0.80, field) * polarFade;
}

vec3 sampleSurface(vec3 n, vec2 uv, bool low) {
    ivec2 sz = textureSize(Sampler0, 0);
    if (sz.x > 512) {
        return texture(Sampler0, uv).rgb;
    }
    // Replace 5x4=20 manual bilinear texture fetches with 5 hardware taps (1 tap in low).
    vec2 fsz = vec2(sz);
    vec2 warp = vec2(fbm3(n * 11.0, true) - 0.5, fbm3(n * 11.0 + vec3(7.3, -4.1, 2.9), true) - 0.5) * 0.018;
    vec2 base = vec2(fract(uv.x + warp.x), clamp(uv.y + warp.y, 0.002, 0.998));
    if (low) {
        return texture(Sampler0, base).rgb;
    }
    vec2 stepUv = vec2(2.4 / fsz.x, 2.4 / fsz.y);
    vec3 acc = texture(Sampler0, base).rgb * 0.36;
    acc += texture(Sampler0, vec2(fract(base.x + stepUv.x), base.y)).rgb * 0.16;
    acc += texture(Sampler0, vec2(fract(base.x - stepUv.x), base.y)).rgb * 0.16;
    acc += texture(Sampler0, vec2(base.x, clamp(base.y + stepUv.y, 0.002, 0.998))).rgb * 0.16;
    acc += texture(Sampler0, vec2(base.x, clamp(base.y - stepUv.y, 0.002, 0.998))).rgb * 0.16;
    return acc;
}

void main() {
    bool low = TimeParams.z > 0.5;
    bool emissive = TimeParams.w > 0.5;
    float timeSec = TimeParams.x;
    float drift = TimeParams.y;
    float rAtmo = max(1.003, TwilightColor.a);
    float rCloud = max(1.001, SurfaceParams.z);

    // Reconstruct exact camera view ray at infinity (view-space w = 0) from NDC.
    // Minecraft bakes view-bobbing translation (T_bob) and rotation (R_bob) into ProjMat;
    // unprojecting a single near-plane point (z = -1, z_near = 0.05) divides T_bob by 0.05
    // and causes +/-60 deg planet wobble while walking. Solving for the w = 0 point along
    // the pixel ray cancels all translation in ProjMat identically while keeping FOV, aspect,
    // and bob/hurt/nausea rotations locked to the bridge window frame.
    vec2 ndc = screenUV * 2.0 - 1.0;
    vec4 v0 = InvProjMat * vec4(ndc, 0.0, 1.0);
    vec4 vz = InvProjMat * vec4(0.0, 0.0, 1.0, 0.0);
    vec3 rayDir = abs(vz.w) > 1e-6
            ? (v0.xyz - (v0.w / vz.w) * vz.xyz)
            : (v0.xyz / max(abs(v0.w), 1e-6));
    vec3 rayView = normalize(rayDir);
    vec3 rd = normalize(mat3(CamToPlanet) * rayView);
    vec3 ro = CamPosPlanet;
    vec3 sunDir = normalize(SunDirPlanet);

    vec2 hitPlanet = raySphere(ro, rd, 1.0);
    vec2 hitAtmo = raySphere(ro, rd, rAtmo);
    bool onPlanet = hitPlanet.x > 0.0;

    vec3 color = vec3(0.0);
    if (!onPlanet) {
        color = spaceBackground(rd, sunDir, low, emissive);
    } else {
        vec3 p = ro + rd * hitPlanet.x;
        vec3 n = normalize(p);
        vec2 uv = sphereUV(n);
        float ndotlRaw = dot(n, sunDir);
        float day = smoothstep(-0.16, 0.28, ndotlRaw);

        // Fast emissive branch — skip normal-mapping, cloud shadows, ocean spec,
        // and full surface diffuse lighting when extracting bloom emission only.
        if (emissive) {
            if (SurfaceParams.x > 0.01) {
                vec3 tex = sampleSurface(n, uv, true);
                float warmth = clamp((tex.r - tex.b) * 1.35 + max(0.0, tex.r - 0.55) * 0.75, 0.0, 1.0);
                float luma = dot(tex, vec3(0.299, 0.587, 0.114));
                float lavaMask = smoothstep(0.58, 0.90, warmth) * smoothstep(0.36, 0.78, luma) * SurfaceParams.x;
                if (lavaMask > 0.002) {
                    float n0 = fbm3(n * 20.0, true);
                    vec3 lavaCol = mix(vec3(0.95, 0.22, 0.03), vec3(1.0, 0.76, 0.26), smoothstep(0.60, 0.96, luma));
                    float lavaPulse = 0.92 + 0.08 * sin(timeSec * 1.6 + n0 * 9.0);
                    color = lavaCol * lavaMask * (0.34 + 0.72 * (1.0 - 0.45 * day)) * lavaPulse * 1.22;
                    vec2 hitCloud = raySphere(ro, rd, rCloud);
                    if (hitCloud.x > 0.0 && hitCloud.x < hitPlanet.x && CloudColor.a > 0.01) {
                        vec3 nc = normalize(ro + rd * hitCloud.x);
                        float cov = sampleClouds(nc, drift, true) * CloudColor.a;
                        color *= (1.0 - cov * 0.65);
                    }
                }
            }
        } else {
            vec3 tex = sampleSurface(n, uv, low);

            // Multi-scale procedural geological detail & crisp orbital normal relief.
            float detailAmp = SurfaceParams.w;
            float n0 = fbm3(n * 20.0, low);
            float n1 = low ? 0.5 : noise3(n * 56.0);
            float n2 = low ? 0.5 : noise3(n * 128.0);
            float relief = (n0 - 0.5) * 0.30 + (n1 - 0.5) * 0.16 + (n2 - 0.5) * 0.08;
            vec3 texDetailed = clamp(tex * (1.0 + relief * detailAmp), 0.0, 1.25);

            // Perturb surface normal gently for crisp terminator topography.
            vec3 bumpedN = n;
            if (!low) {
                float eps = 0.015;
                vec3 t1 = normalize(abs(n.y) < 0.9 ? cross(vec3(0.0, 1.0, 0.0), n) : cross(vec3(1.0, 0.0, 0.0), n));
                vec3 t2 = cross(n, t1);
                float hC = n0;
                float hX = fbm3((n + t1 * eps) * 18.0, true);
                float hY = fbm3((n + t2 * eps) * 18.0, true);
                bumpedN = normalize(n + (t1 * (hC - hX) + t2 * (hC - hY)) * (1.45 * detailAmp));
            }

            float ndotl = dot(bumpedN, sunDir);
            float diffuse = max(0.0, ndotl) * smoothstep(-0.18, 0.14, ndotlRaw);
            float terminatorBand = exp(-pow((ndotlRaw + 0.02) * 5.8, 2.0));

            float warmth = clamp((tex.r - tex.b) * 1.35 + max(0.0, tex.r - 0.55) * 0.75, 0.0, 1.0);
            float luma = dot(tex, vec3(0.299, 0.587, 0.114));
            float lavaMask = smoothstep(0.58, 0.90, warmth) * smoothstep(0.36, 0.78, luma) * SurfaceParams.x;

            float cloudShadow = 1.0;
            if (CloudColor.a > 0.02) {
                vec3 shadowPt = normalize(n + sunDir * (rCloud - 1.0) * 1.4);
                float cShad = sampleClouds(shadowPt, drift, low);
                cloudShadow = 1.0 - cShad * CloudColor.a * 0.42 * day;
            }

            float spec = 0.0;
            if (SurfaceParams.y > 0.01 && day > 0.05) {
                float waterMask = smoothstep(0.06, 0.22, tex.b - max(tex.r, tex.g) * 0.85);
                vec3 hVec = normalize(sunDir - rd);
                spec = pow(max(0.0, dot(n, hVec)), 42.0) * waterMask * SurfaceParams.y * day * cloudShadow;
            }

            vec3 nightAmb = mix(vec3(0.016, 0.024, 0.042), AtmoColor.rgb * 0.08, 0.35);
            vec3 sunLight = mix(TwilightColor.rgb * 1.15, vec3(1.06, 1.02, 0.96), smoothstep(-0.04, 0.32, ndotlRaw));
            vec3 surfaceLit = texDetailed * (nightAmb + sunLight * diffuse * 1.18 * cloudShadow)
                            + texDetailed * TwilightColor.rgb * terminatorBand * 0.16 * cloudShadow
                            + vec3(0.95, 0.97, 1.0) * spec * 0.55;

            vec3 lavaCol = mix(vec3(0.95, 0.22, 0.03), vec3(1.0, 0.76, 0.26), smoothstep(0.60, 0.96, luma));
            float lavaPulse = 0.92 + 0.08 * sin(timeSec * 1.6 + n0 * 9.0);
            vec3 lavaGlow = lavaCol * lavaMask * (0.34 + 0.72 * (1.0 - 0.45 * day)) * lavaPulse;
            color = surfaceLit + lavaGlow;

            vec2 hitCloud = raySphere(ro, rd, rCloud);
            if (hitCloud.x > 0.0 && hitCloud.x < hitPlanet.x && CloudColor.a > 0.01) {
                vec3 pc = ro + rd * hitCloud.x;
                vec3 nc = normalize(pc);
                float cov = sampleClouds(nc, drift, low) * CloudColor.a;
                if (cov > 0.005) {
                    float cNdotL = dot(nc, sunDir);
                    float cDay = smoothstep(-0.18, 0.24, cNdotL);
                    float cTerm = exp(-pow((cNdotL + 0.03) * 5.2, 2.0));
                    vec3 cSun = mix(TwilightColor.rgb * 1.1, CloudColor.rgb * 1.12, smoothstep(-0.05, 0.32, cNdotL));
                    vec3 cNight = nightAmb * 1.15 + lavaCol * SurfaceParams.x * 0.08 * (1.0 - cDay);
                    vec3 cCol = cNight + cSun * max(0.0, cNdotL + 0.08) * 0.98 + TwilightColor.rgb * cTerm * 0.14;
                    color = mix(color, cCol, clamp(cov, 0.0, 0.92));
                }
            }
        }
    }

    // Physical optical-path atmospheric scattering shell (R = 1.0 .. rAtmo).
    if (hitAtmo.y > 0.0) {
        float tStart = max(0.0, hitAtmo.x);
        float tEnd = onPlanet ? min(hitAtmo.y, hitPlanet.x) : hitAtmo.y;
        float seg = max(0.0, tEnd - tStart);
        if (seg > 0.0005) {
            float shellH = max(0.002, rAtmo - 1.0);
            float scaleH = shellH * 0.27;
            int steps = low ? 2 : 6;
            float dt = seg / float(steps);
            vec3 scatterAcc = vec3(0.0);
            float opticalDepth = 0.0;
            for (int i = 0; i < 6; i++) {
                if (i >= steps) break;
                float tMid = tStart + (float(i) + 0.5) * dt;
                vec3 sp = ro + rd * tMid;
                float r = length(sp);
                float h = max(0.0, r - 1.0);
                float dens = exp(-h / scaleH) * smoothstep(shellH, shellH * 0.15, h);
                vec3 sn = sp / max(r, 1e-4);
                float sSun = dot(sn, sunDir);
                float sunVis = smoothstep(-0.24, 0.28, sSun);
                float twilight = exp(-pow((sSun + 0.05) * 4.2, 2.0));
                vec3 localTint = mix(AtmoColor.rgb, TwilightColor.rgb, clamp(twilight * 0.85, 0.0, 0.92));
                scatterAcc += localTint * dens * (0.045 + 0.955 * sunVis) * dt;
                opticalDepth += dens * dt;
            }

            // Grazing Fresnel enhancement & clean non-washed nadir attenuation.
            float cosTheta = dot(rd, sunDir);
            float mie = 0.55 + 0.45 * pow(max(0.0, cosTheta), 4.0);
            float limbBoost = 1.0;
            if (onPlanet) {
                vec3 nHit = normalize(ro + rd * hitPlanet.x);
                float ndotv = clamp(dot(nHit, -rd), 0.0, 1.0);
                float fresnel = pow(1.0 - ndotv, 3.6);
                // Keep direct nadir view crisp & unsaturated while giving a vivid horizon arc.
                limbBoost = 0.14 + 1.55 * fresnel;
            } else {
                // Grazing outer space halo fading smoothly to zero at rAtmo.
                float closest = length(ro - rd * dot(ro, rd));
                float rimFade = smoothstep(rAtmo, 1.0, closest);
                limbBoost = 1.65 * pow(rimFade, 1.45);
            }

            vec3 atmoLight = scatterAcc * (AtmoColor.a * 4.4 * mie * limbBoost);

            if (emissive) {
                // Only extract the bright sunlit atmospheric crescent arc for SelectiveBloom!
                vec3 brightArc = max(vec3(0.0), atmoLight - vec3(0.14)) * 2.15;
                color += brightArc;
            } else {
                // Gentle aerial perspective without whitening direct downward surface.
                if (onPlanet) {
                    color = color * (1.0 - clamp(opticalDepth * 0.22 * limbBoost, 0.0, 0.35)) + atmoLight;
                } else {
                    color += atmoLight;
                }
            }
        }
    }

    if (emissive) {
        fragColor = vec4(clamp(color, 0.0, 1.5), 1.0);
    } else {
        // Gentle filmic shoulder so sunlit rims & lava stay rich without hard clipping.
        vec3 mapped = color / (vec3(1.0) + color * 0.22);
        fragColor = vec4(clamp(mapped, 0.0, 1.0), 1.0);
    }
}
