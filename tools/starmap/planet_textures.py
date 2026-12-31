"""Generate the original  star-map pixel art. Python 3.10+, standard library.

Run without options to regenerate the installed source textures. --check compares
decoded pixels and the six hand-lettered glyphs without writing texture files.
--preview FILE also makes an orthographic reference sheet (not a game capture).
"""
import argparse
import binascii
import math
import struct
import zlib
from pathlib import Path

OUT = Path(__file__).resolve().parents[2] / 'src/main/resources/assets/hd2mission/textures/starmap'
W, H = 256, 128
TAU = math.tau
NAMES = ('earth', 'basalt', 'ice', 'desert', 'gas', 'ember')


def rgb(n):
    return (n >> 16, n >> 8 & 255, n & 255)


def mix(a, b, t):
    t = min(1., max(0., t))
    return tuple(round(x + (y - x) * t) for x, y in zip(a, b))


def band(x, colors):
    return rgb(colors[min(len(colors) - 1, max(0, int(len(colors) * x)))])


def png(w, h, pixels):
    def chunk(name, data):
        return struct.pack('>I', len(data)) + name + data + struct.pack('>I', binascii.crc32(name + data))
    assert len(pixels) == w * h
    raw = b''.join(b'\0' + b''.join(map(bytes, pixels[j:j+w])) for j in range(0, len(pixels), w))
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b''))


def smooth(x):
    return x*x*(3 - 2*x)


def lattice(x, y, z):
    n = (x * 439717 + y * 202771 + z * 981143) & 0xffffffff
    n = ((n ^ n >> 13) * 0x45d9f3b) & 0xffffffff
    n = ((n ^ n >> 16) * 0x45d9f3b) & 0xffffffff
    return (n ^ n >> 16) / 2147483647.5 - 1


def noise(point, scale, seed):
    # Volume noise, sampled on the unit sphere. Both map edges touch the same
    # volume, including when the user drags across the longitude seam.
    x, y, z = (q * scale + seed for q in point)
    i, j, k = math.floor(x), math.floor(y), math.floor(z)
    a, b, c = smooth(x-i), smooth(y-j), smooth(z-k)
    def plane(v):
        return ((1-b)*((1-a)*lattice(i,j,v) + a*lattice(i+1,j,v))
                + b*((1-a)*lattice(i,j+1,v) + a*lattice(i+1,j+1,v)))
    return (1-c)*plane(k) + c*plane(k+1)


# A deliberately simplified, hand-plotted pixel map. Each contour lists
# (longitude, latitude) degrees. No geographic image or font is imported.
CONTINENTS = [
    [(-168,66),(-154,71),(-128,69),(-121,74),(-100,72),(-85,70),(-78,63),
     (-97,61),(-96,55),(-84,50),(-79,59),(-63,59),(-57,49),(-70,45),(-76,36),
     (-81,28),(-82,25),(-85,31),(-95,29),(-98,21),(-90,17),(-89,21),(-85,18),
     (-79,8),(-83,8),(-91,14),(-104,19),(-117,31),(-123,41),(-127,51),(-140,59),
     (-152,58),(-161,56),(-164,61),(-159,64)],
    [(-80,9),(-72,12),(-62,10),(-51,3),(-47,-2),(-35,-6),(-38,-15),(-42,-23),
     (-49,-26),(-52,-32),(-62,-40),(-65,-47),(-66,-54),(-73,-52),(-76,-40),
     (-72,-23),(-78,-11),(-81,-3),(-78,3)],
    [(-74,77),(-58,82),(-25,83),(-14,74),(-22,68),(-44,60),(-52,64),(-55,73)],
    [(-17,16),(-16,27),(-8,35),(9,37),(12,32),(20,33),(31,31),(35,22),
     (44,11),(51,12),(49,6),(42,0),(40,-10),(35,-17),(33,-25),
     (27,-34),(18,-35),(12,-26),(13,-15),(10,-4),(9,4),(2,6),(-8,5),(-16,11)],
    [(-10,36),(-9,44),(-3,44),(-5,49),(6,54),(14,54),(20,58),(26,61),(22,67),
     (18,59),(10,56),(5,60),(12,66),(24,71),(37,69),(32,64),(49,68),(65,70),
     (72,73),(80,71),(98,77),(117,72),(131,73),(143,71),(154,65),(174,69),
     (179,65),(171,61),(162,58),(158,50),(159,59),(145,60),(139,56),(141,50),
     (136,44),(128,41),(129,36),(125,34),(122,41),(117,37),(122,31),(116,23),
     (108,20),(108,10),(104,8),(100,14),(103,3),(100,7),(94,18),(91,23),
     (85,20),(80,9),(76,8),(71,21),(66,25),(59,25),(56,28),(52,27),(48,30),
     (51,24),(57,23),(57,19),(48,14),(43,13),(34,28),(32,32),(36,36),
     (28,36),(25,41),(22,36),(17,42),(12,44),(16,38),(12,39),(9,44),(3,43),(0,39)],
    [(-8,57),(-5,59),(-2,56),(1,51),(-5,50),(-4,54)],
    [(-10,55),(-6,54),(-7,52),(-10,51)], [(-24,66),(-14,65),(-17,63),(-22,63)],
    [(47,-15),(50,-12),(49,-20),(44,-25),(44,-18)],
    [(112,-22),(120,-17),(130,-11),(137,-12),(141,-17),(144,-11),(153,-25),
     (150,-35),(140,-39),(133,-32),(126,-32),(116,-35),(113,-28)],
    [(166,-45),(173,-40),(179,-37),(176,-42),(168,-47)],
    [(130,32),(136,36),(141,42),(141,36),(136,34)],
    [(106,5),(118,6),(118,-3),(111,-4)], [(94,6),(104,-3),(107,-7),(101,-4)],
    [(107,-7),(117,-7),(126,-9),(118,-9)], [(131,-3),(145,-4),(152,-10),(139,-8)],
    [(120,18),(124,11),(126,6),(121,9)], [(-84,23),(-79,23),(-75,20),(-82,21)],
]


def inside(x, y, contour):
    prev_x, prev_y = contour[-1]
    yes = False
    for px, py in contour:
        if (py > y) != (prev_y > y) and x < (prev_x-px)*(y-py)/(prev_y-py) + px:
            yes = not yes
        prev_x, prev_y = px, py
    return yes


def surface(i, j):
    lon, lat = (i+.5)*TAU/W - math.pi, math.pi/2 - (j+.5)*math.pi/H
    return (math.cos(lat)*math.sin(lon), math.sin(lat), math.cos(lat)*math.cos(lon))


def terrestrial():
    land, field = set(), {}
    for j in range(H):
        for i in range(W):
            point = surface(i, j)
            rough = noise(point, 27, 4)
            a = noise(point, 10, 76)
            lon = (i+.5)*360/W - 180 + rough*1.5 + a*2
            lat = 90 - (j+.5)*180/H + a*2 + rough
            if lat < -71 + a*5 or any(inside(lon, lat, c) for c in CONTINENTS):
                land.add((i,j))
            field[i,j] = (lat, a, rough, noise(point, 6, 2))
    result = []
    for (i,j), (lat, a, rough, b) in field.items():
        point = surface(i, j)
        if (i,j) in land:
            if abs(lat) > 66 + 5*b or (42 < lat < 54 and j < 33 and a > .54):
                color = band(.57 + a*.75, [0x78b0c3,0xb4d9d3,0xe3f9ee])
            elif 15 < lat < 33 + 4*b and 114 < i < 173 or (-33 < lat < -18 and 212 < i < 238):
                color = band(.5 + .45*a + .3*rough, [0xa78c5b,0xc5b46e,0xe6ce8d,0xf8e8ac])
            else:
                color = band(.58 + .47*a + .34*b + .13*rough - .1*abs(point[1]),
                             [0x225758,0x27775c,0x3ca063,0x78c574,0xb5d780,0xddda9c])
        elif any(((i+di)%W,j+dj) in land for di,dj in [(1,0),(-1,0),(0,1),(0,-1)]):
            color = rgb(0x5cdfce)
        elif lat > 83 + a*4:
            color = rgb(0xc7edf7)
        else:
            color = band(.47 + .43*b + .17*a + rough*.07, [0x123472,0x12448d,0x1359aa,0x166fbe,0x1989c2,0x1faac6])
        x,y,z = point
        air = (x, y*2.25+noise(point, 4, 55)*.23, z)
        clouds = noise(air, 7, 7)*.75 + noise(air, 16, 33)*.33 + rough*.20
        if clouds > .28:
            color = mix(color, rgb(0xf4ffff), .52 if clouds < .43 else .93)
        result.append(color)
    return result


def mineral(point, appearance):
    x,y,z = point
    a = noise(point, 3, 151)
    b = noise(point, 9, 94)
    c = noise(point, 19, 7)
    d = noise(point, 42, 62)
    field = a + .56*b + .27*c + .12*d
    grit = .52 + .58*b + .35*c + .19*d
    if appearance == 'basalt':
        seam = abs(field*.91 + .28)
        if seam < .14:
            return band(seam/.14, [0xffec93,0xffb336,0xf97127,0xc04c27,0x703b37])
        return band(grit*.81 + .22*field, [0x172437,0x263549,0x384756,0x5c6870,0x7c7e82,0xb3aca1])
    if appearance == 'ice':
        ridges = abs(field) + .09*d
        return band(ridges*1.07, [0x134887,0x156da8,0x35b2cd,0x77dde6,0xd8fcff,0x95d2f4,0xe9fdff])
    if appearance == 'desert':
        dunes = .21*math.sin(49*(y + .18*a + .07*b))
        return band(.5+.39*field + dunes + .06*d, [0x833b42,0xae5134,0xd77139,0xf29745,0xf8b863,0xf6d082,0xffecd6])
    if appearance == 'gas':
        # Tilted bands, two storms with elliptical cores, and trailing vortices.
        row = y + .12*x + .025*b + .012*c
        for px,py,pz in ((.36,-.24,.90),(-.42,.27,-.87)):
            r = math.sqrt(((x-px)*.62)**2 + (y-py)**2 + ((z-pz)*.6)**2)
            row += (x-px)*.36*math.exp(-23*r*r)
            if r < .14:
                return band(r/.14+.045*d, [0x431b7b,0x842c93,0xf090b1,0xffcdba,0xbd73ac,0x792798])
        bands = .61*math.sin(row*24+a) + .24*math.sin(row*85) + .13*math.sin(row*142)
        return band(.47+.53*bands+.06*d, [0x2b215b,0x4e378a,0x7755be,0xb47ccb,0xde9dcd,0xffc9db])
    return band(.54+.47*field + math.sin((a+b+c*.23)*17)*.17 + .1*d,
                [0x731a54,0x9f204f,0xc32a47,0xe33d43,0xff5941,0xff8e46,0xffc061,0xffefa8])


# Original single-line glyphs on a 20 x 20 design grid. Adjacent rails are
# separated by a clear row even on the low-resolution nearest-filtered map.
GLYPHS = {
    '准': [[(0,2),(3,5)],[(0,17),(4,11)],[(10,0),(5,8)],[(8,5),(8,19)],
           [(13,0),(15,3)],[(8,4),(19,4)],[(8,8),(18,8)],[(8,12),(18,12)],[(8,17),(19,17)],[(14,4),(14,17)]],
    '备': [[(7,0),(1,6)],[(5,2),(16,2),(12,6),(6,8),(0,9)],[(5,3),(10,6),(15,8),(19,9)],
           [(3,19),(3,10),(16,10),(16,19)],[(3,14),(16,14)],[(3,18),(16,18)],[(10,10),(10,18)]],
    '出': [[(2,2),(2,8),(17,8),(17,2)],[(10,0),(10,17)],[(1,12),(1,19)],[(1,17),(18,17)],[(18,12),(18,19)]],
    '击': [[(3,4),(16,4)],[(0,9),(19,9)],[(10,0),(10,17)],[(2,13),(2,18)],[(2,17),(17,17)],[(17,13),(17,19)]],
    '请': [[(2,1),(4,4)],[(0,7),(3,7),(3,17),(6,14)],
          [(7,2),(18,2)],[(8,5),(17,5)],[(6,8),(19,8)],[(13,0),(13,8)],
          [(8,19),(8,10),(17,10),(17,19),(15,19)],[(8,13),(17,13)],[(8,16),(17,16)]],
    '进': [[(1,1),(4,4)],[(0,8),(4,8),(4,15),(0,18)],[(4,15),(8,18),(19,18)],
          [(6,4),(18,4)],[(5,10),(19,10)],[(9,0),(9,10),(8,13),(6,15)],[(15,0),(15,16)]],
    '入': [[(5,0),(8,2),(11,9),(14,14),(19,19)],[(9,6),(7,12),(4,16),(0,19)]],
    '空': [[(8,0),(10,2)],[(1,7),(1,4),(18,4),(18,7)],
          [(7,6),(2,10)],[(12,6),(17,10)],[(4,12),(15,12)],[(9,12),(9,18)],[(0,18),(19,18)]],
    '降': [[(1,19),(1,1),(6,1),(4,7),(6,11),(6,14),(4,15),(3,15)],
          [(11,0),(7,5)],[(10,2),(17,2),(14,6),(11,8),(7,9)],[(9,4),(13,7),(19,9)],
          [(8,12),(18,12)],[(14,10),(14,19)],[(9,13),(8,16),(19,16)]],
    '舱': [[(5,0),(4,3)],[(0,19),(2,13),(2,3),(8,3),(8,19),(6,19)],
          [(4,6),(5,8)],[(4,12),(5,14)],[(0,10),(9,10)],
          [(9,7),(12,4),(14,0),(16,4),(19,7)],[(11,8),(18,8),(17,13),(15,13)],
          [(11,8),(11,17),(12,18),(18,18),(19,16)]],
    '喷': [[(0,5),(4,5),(4,13),(0,13),(0,5)],
          [(8,3),(18,3)],[(13,0),(13,6)],
          [(6,6),(19,6)],[(9,4),(9,8)],[(17,4),(17,8)],
          [(8,16),(8,9),(17,9),(17,16)],[(12,11),(12,16)],
          [(12,16),(7,19)],[(14,16),(19,19)]],
    '射': [[(5,0),(3,3)],[(2,13),(2,3),(8,3),(8,19),(6,19)],
          [(2,6),(8,6)],[(2,9),(8,9)],[(0,13),(10,11)],
          [(10,7),(6,13),(0,18)],
          [(11,7),(19,7)],[(16,0),(16,19),(13,19)],[(12,11),(14,14)]],
}
PHRASE = '进入喷射舱'
LEGACY_PHRASE = '请进入空降舱'


def lettering(phrase=PHRASE):
    w, h = 320, 52
    ink = rgb(0x100e0a)
    row_colors = [0xfff7a4, 0xcc871f] + [0xffd833]*22 + [0xcc871f,0xfff7a4]
    pixels = [rgb(row_colors[y//2]) for y in range(h) for x in range(w)]
    def stroke(x0, y0, x1, y1):
        # The 3-pixel nib leaves clear gaps between adjacent Chinese strokes.
        n = 2*max(abs(x0-x1), abs(y0-y1), 1)
        for s in range(n+1):
            x, y = round(2*(x0+(x1-x0)*s/n)), round(2*(y0+(y1-y0)*s/n))+1
            for dx in (0,1,2):
                for dy in (0,1,2):
                    pixels[(y+dy)*w+x+dx] = ink
    for i, ch in enumerate(phrase):
        if len(phrase) == 6:
            origin = 3 + 23*i
        elif len(phrase) == 5:
            origin = 6 + 27*i
        else:
            origin = 9 + 32*i
        for line in GLYPHS[ch]:
            for (ax,ay),(bx,by) in zip(line, line[1:]):
                stroke(origin+ax, 2+ay, origin+bx, 2+by)
    for x in (143, 149):
        stroke(x,7,x+4,12)
        stroke(x+4,12,x,17)
    assert all(pixels[y*w]==pixels[y*w+w-1] for y in range(h))
    return w, h, pixels


def reference(file, maps, belt):
    # Front-facing orthographic and cylindrical samples. Reuse the texture UV
    # convention from PlanetMesh; this reference has no Minecraft shader effects.
    size, width, height = 320, 960, 764
    bg = rgb(0x071322)
    pix = [bg]*(width*height)
    for index, image in enumerate(maps):
        x0, y0 = 160+(index%3)*size, 160+(index//3)*size
        for j in range(-142,143):
            for i in range(-142,143):
                x, y = i/140, -j/140
                if x*x+y*y > 1: continue
                z = math.sqrt(max(0,1-x*x-y*y))
                u = (math.atan2(x,z)/TAU+.5)*W
                v = (.5-math.asin(y)/math.pi)*H
                c = image[int(u)%W+min(H-1,int(v))*W]
                light = min(1,.38+.78*max(0,-.48*x+.63*y+.61*z))
                c = tuple(round(q*light) for q in c)
                pix[(y0+j)*width+x0+i] = mix(c, rgb(0x91efff), .74*(1-z)**3)
    w,h,ink = belt
    for j in range(h*2):
        for i in range(w*2):
            pix[(j+643)*width+i+160] = ink[(j//2)*w+i//2]
    file.write_bytes(png(width,height,pix))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--preview', type=Path)
    args = parser.parse_args()
    maps = [terrestrial()] + [[mineral(surface(i,j), name) for j in range(H) for i in range(W)]
                             for name in NAMES[1:]]
    belt = lettering(PHRASE)
    legacy_belt = lettering(LEGACY_PHRASE)
    if not args.check: OUT.mkdir(parents=True, exist_ok=True)
    for name, shape in [*((k,(W,H,m)) for k,m in zip(NAMES,maps)),
                        ('boarding',belt), ('boarding_legacy',legacy_belt), ('ready',lettering('准备出击'))]:
        path = OUT/(name+'.png')
        encoded = png(*shape)
        if args.check:
            actual = path.read_bytes()
            assert actual[:33] == encoded[:33] and b'IDAT' in actual, name
            assert zlib.decompress(actual[41:]) == zlib.decompress(encoded[41:]), name
            assert binascii.crc32(actual[37:-16]) == int.from_bytes(actual[-16:-12],'big'), name
        else:
            path.write_bytes(encoded)
        print(name, shape[0], shape[1], 'colors',len(set(shape[2])))
    if args.preview: reference(args.preview,maps,belt)
    print('Phrase:', PHRASE)


if __name__ == '__main__':
    main()
