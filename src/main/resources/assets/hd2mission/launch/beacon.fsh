#version 150
uniform sampler2D Sampler0;
uniform mat4 ToWorld;
uniform vec3 Origin;
uniform vec3 Aim;
in vec2 uv;
out vec4 fragColor;

// A double-sided amber reflector with two horizontal lobes pitched towards the floor.
float reflector(vec3 d, vec2 aim) {
    float dist = max(length(d), .001);
    float down = -d.y / dist;
    float cone = abs(dot(d.xz, aim)) / dist * .78 + down * .625;
    return smoothstep(.76,.99,cone) * (.46+.54*smoothstep(.94,.999,cone));
}
vec3 lamp(vec3 hit, vec3 pos, vec2 aim, vec3 ray, float depth) {
    vec3 d=hit-pos;
    float radius=length(d);
    // The far side of the opaque deck, space outside the bridge and the player UI receive no projected wash.
    float surface=0.;
    if (radius<11. && hit.y>72.7 && hit.y<83.2 && hit.z>6.1 && hit.z<22.5 && abs(hit.x)<17.8) {
        float spill=.12*exp(-.14*radius*radius);
        float direct=reflector(d,aim) * (1.-smoothstep(5.,11.,radius));
        surface=spill + direct*.61;
    }

    // Restrict scattering to the segment between the eye and the actual opaque surface.
    vec3 toLamp=pos-Origin;
    float nearRay=dot(toLamp,ray);
    float perpendicular=length(toLamp-nearRay*ray);
    float fog=0.;
    if (perpendicular<8. && depth>nearRay-7.) {
        float last=min(nearRay+6.,depth);
        float first=max(nearRay-6.,0.);
        float stepLength=max(0.,last-first)*.125;
        for (int i=0;i<8;i++) {
            vec3 q=ray*(first+(float(i)+.5)*stepLength)-toLamp;
            fog+=reflector(q,aim)*max(0.,1.-length(q)*.13);
        }
        fog*=stepLength*.044;
    }
    float facing=pow(abs(dot(ray.xz,aim)),8.);
    float visible=smoothstep(nearRay-1.2,nearRay-.35,depth);
    float halo=visible*(.4+.6*facing)*(.54*exp(-1.42*perpendicular*perpendicular)+.12*exp(-.14*perpendicular*perpendicular));
    return vec3(1.,.36,.037)*(surface+fog)+vec3(1.,.55,.12)*halo;
}
void main() {
    if (Aim.z>0.) {
        fragColor=texture(Sampler0,uv);
        return;
    }
    float depth=texture(Sampler0,uv).r;
    vec4 point=ToWorld*vec4(uv*2.-1.,depth*2.-1.,1.);
    vec3 eyeRay=point.xyz/point.w;
    vec3 hit=Origin+eyeRay;
    vec3 ray=normalize(eyeRay);
    vec3 light=lamp(hit,vec3(-10.,80.55,13.5),Aim.xy,ray,length(eyeRay))
              +lamp(hit,vec3(10.,80.55,13.5),vec2(-Aim.x,Aim.y),ray,length(eyeRay));
    fragColor=vec4(min(vec3(.91),light),1.);
}