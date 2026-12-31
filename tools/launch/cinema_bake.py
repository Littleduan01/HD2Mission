"""Bake SS Liberty's static cube transforms only. Keep all four original animation curves.
Run with Python 3.10+, --check compares bytes without modifying the resource directory.
"""
from collections import defaultdict
from hashlib import sha256
from math import radians, sin, cos, sqrt
from pathlib import Path
from random import Random
from struct import pack
import json, sys, zlib

MOD = Path(__file__).resolve().parents[2]
SOURCE = MOD.parents[1] / "outputs/super_destroyer_minecraft/hellpod_reentry"
TARGET = MOD / "src/main/resources/assets/hd2mission/launch"
CHECK = "--check" in sys.argv
# xyz corner index, right-handed BB project. Top left, top right, bottom right, bottom left.
FACES = dict(north=(3, 2, 0, 1), south=(6, 7, 5, 4), west=(2, 6, 4, 0),
             east=(7, 3, 1, 5), up=(2, 3, 7, 6), down=(4, 5, 1, 0))


def rotate(v, element):
    pivot = element["origin"]
    rel = [a-b for a,b in zip(v,pivot)]
    for axis, angle in enumerate(element.get("rotation", ())):
        if not angle:
            continue
        i,j = (axis+1)%3, (axis+2)%3
        c,s = cos(radians(angle)), sin(radians(angle))
        rel[i],rel[j] = c*rel[i]-s*rel[j], s*rel[i]+c*rel[j]
    return tuple(a+b for a,b in zip(rel,pivot))


def shade(p):
    a,b = ([x-y for x,y in zip(p[i],p[0])] for i in (3,1))
    n = [a[i-2]*b[i-1]-a[i-1]*b[i-2] for i in range(3)]
    length = sqrt(sum(x*x for x in n))
    if length == 0:
        return 0xffffffff
    x,y,z = (v/length for v in n)
    light = .69 + .27*max(0, .46*x-.66*y+.6*z) + .12*max(0, -.6*x+.7*y-.4*z)
    return int(min(1., light)*255)*0x010101 | 0xff000000


def bake(model):
    groups = {g["uuid"]:g for g in model["groups"]}
    elements = {e["uuid"]:e for e in model["elements"]}
    clips = {a["name"]:a for a in model["animations"]}
    tracks = [clips["animation.ss_liberty.launch_0"+str(i)]["animators"] for i in range(1,5)]
    mobile = {key for clip in tracks for key in clip}
    nodes = [("hull", -1, (0,0,0), None)]
    faces = defaultdict(list)
    def visit(item, ancestors, owner):
        if isinstance(item,dict):
            bone = groups[item["uuid"]]
            if item["uuid"] in mobile:
                assert not any(bone["rotation"]) and not any(any(a["rotation"]) for a in ancestors)
                nodes.append((bone["name"], owner, bone["origin"], item["uuid"]))
                owner = len(nodes)-1
            for child in item["children"]:
                visit(child,[bone]+ancestors,owner)
            return
        cube = elements[item]
        assert cube["type"] == "cube" and cube["export"] and not cube.get("inflate")
        corners = []
        for index in range(8):
            v = [cube["to" if index&(1<<i) else "from"][i] for i in range(3)]
            for transform in [cube]+ancestors:
                v = rotate(v,transform)
            corners.append(v)
        for name,f in cube["faces"].items():
            if f.get("texture") is None:
                continue
            assert f["texture"] == 0 and not f.get("rotation")
            u,v,s,t = f["uv"]
            p = [corners[i] for i in FACES[name]]
            color = 0xffffffff if nodes[owner][1]>0 else shade(p)
            face = bytearray(pack(">I",color))
            for pos,uv in zip(p,((u,v),(s,v),(s,t),(u,t))):
                face.extend(pack(">5f",*pos, uv[0]/768, uv[1]/512))
            faces[owner].append(face)
    for item in model["outliner"]:
        visit(item,[],0)
    assert sum(map(len,faces.values())) == 4677 and len(nodes)==21
    out = bytearray(b"LIB1"+pack(">i",len(nodes)))
    keys = 0
    for i,(name,parent,pivot,uid) in enumerate(nodes):
        out.extend(pack(">H",len(name))+name.encode("ascii")+pack(">i3fi",parent,*pivot,len(faces[i])))
        out.extend(b"".join(faces[i]))
        for clip in tracks:
            frames = clip.get(uid,{}).get("keyframes",[])
            for channel in ("position","rotation","scale"):
                curve = sorted((k for k in frames if k["channel"]==channel),key=lambda k:k["time"])
                out.extend(pack(">i",len(curve)))
                for k in curve:
                    assert k["interpolation"]=="linear" and len(k["data_points"])==1
                    out.extend(pack(">4f",k["time"],*(float(k["data_points"][0][axis]) for axis in "xyz")))
                    keys+=1
    assert keys==1700
    print("959 cubes, 4677 faces, 21 rigid batches, 4 clips,",keys,"keyframes")
    return zlib.compress(out,9)


def atmosphere():
    """A periodic field with 7 octaves. Rendered on receding planes, no image inputs."""
    n=256
    rng=Random(16)
    field=[0.]*(n*n)
    for j in range(7):
        side=4<<j
        samples=[rng.uniform(-1.,1.) for _ in range(side*side)]
        for i in range(n*n):
            y,x=divmod(i,n)
            u,v=x*side/n,y*side/n
            x0,y0=int(u),int(v)
            x1,y1=(x0+1)%side,(y0+1)%side
            u,v=u-x0,v-y0
            u,v=u*u*(3-2*u),v*v*(3-2*v)
            a=samples[y0*side+x0]*(1-u)+samples[y0*side+x1]*u
            b=samples[y1*side+x0]*(1-u)+samples[y1*side+x1]*u
            field[i]+=(a*(1-v)+b*v)*(.63**j)
    def chunk(tag,data):
        return pack(">I",len(data))+tag+data+pack(">I",zlib.crc32(tag+data))
    raw=bytearray()
    for i,f in enumerate(field):
        if i%n==0:
            raw.append(0)
        light=max(0,min(1,.38+f*.45))
        raw.extend((round(158+97*light),round(240*light**1.5)))
    return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",pack(">IIBBBBB",n,n,8,4,0,0,0))
            +chunk(b"IDAT",zlib.compress(raw,9))+chunk(b"IEND",b""))


def output(name,data):
    if CHECK:
        # zlib can encode the same stream differently on another machine.
        current=(TARGET/name).read_bytes()
        assert current==data or (name.endswith(".bin") and zlib.decompress(current)==zlib.decompress(data))
    else:
        TARGET.mkdir(parents=True,exist_ok=True)
        (TARGET/name).write_bytes(data)
    print(name,len(data),sha256(data).hexdigest())


if __name__=="__main__":
    raw=(SOURCE/"SS_Liberty_Reentry.bbmodel").read_bytes()
    assert sha256(raw).hexdigest()=="11dc8ba57b6b052018d99c18298d475a1d09f66a8c2f0be93d1b7c44468ea992"
    output("liberty.bin",bake(json.loads(raw)))
    output("ss_liberty.png",(SOURCE/"ss_liberty.png").read_bytes())
    output("atmosphere.png",atmosphere())