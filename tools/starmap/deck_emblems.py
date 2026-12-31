"""Generates unified pure-white Super Earth deck emblem overrides and the overhead bridge
black screen texture, packaged inside HD2Mission's top-priority built-in resource pack
(resourcepacks/deck_emblems) so Eclipse-R3.1-World.zip stays unmodified.

Run offline with Python 3.12 + numpy:
    uv run --offline --python 3.12 --with numpy mods/HD2Mission/tools/starmap/deck_emblems.py
"""
import argparse
import io
import json
import math
import struct
import zipfile
import zlib
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[4]
R31_ZIP = ROOT / 'maps/expedition-deck/R3.1/Eclipse-R3.1-World.zip'
PACK_ROOT = ROOT / 'mods/HD2Mission/src/main/resources/resourcepacks/deck_emblems'
MISSION_TEX = ROOT / 'mods/HD2Mission/src/main/resources/assets/hd2mission/textures/starmap'


# --- Minimal lossless RGBA PNG reader/writer (zero external image deps) ---

def read_png_rgba(raw: bytes) -> np.ndarray:
    assert raw[:8] == b'\x89PNG\r\n\x1a\n'
    pos = 8
    w = h = bit_depth = color_type = 0
    idat = bytearray()
    palette = None
    trns = None
    while pos < len(raw):
        ln = struct.unpack('>I', raw[pos:pos + 4])[0]
        ctype = raw[pos + 4:pos + 8]
        data = raw[pos + 8:pos + 8 + ln]
        pos += 12 + ln
        if ctype == b'IHDR':
            w, h, bit_depth, color_type, comp, filt, interlace = struct.unpack('>IIBBBBB', data)
            assert bit_depth == 8 and comp == 0 and filt == 0 and interlace == 0
        elif ctype == b'PLTE':
            palette = [data[i:i + 3] for i in range(0, len(data), 3)]
        elif ctype == b'tRNS':
            trns = data
        elif ctype == b'IDAT':
            idat.extend(data)
        elif ctype == b'IEND':
            break
    decompressed = zlib.decompress(bytes(idat))
    bpp = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}[color_type]
    stride = w * bpp
    rows = np.zeros((h, stride), dtype=np.uint8)
    idx = 0
    for y in range(h):
        ftype = decompressed[idx]
        idx += 1
        row = np.frombuffer(decompressed[idx:idx + stride], dtype=np.uint8).copy()
        idx += stride
        prev = rows[y - 1] if y > 0 else np.zeros(stride, dtype=np.uint8)
        if ftype == 1:
            for x in range(bpp, stride):
                row[x] = (int(row[x]) + int(row[x - bpp])) & 0xFF
        elif ftype == 2:
            row = ((row.astype(np.int32) + prev.astype(np.int32)) & 0xFF).astype(np.uint8)
        elif ftype == 3:
            for x in range(stride):
                a = int(row[x - bpp]) if x >= bpp else 0
                b = int(prev[x])
                row[x] = (int(row[x]) + ((a + b) >> 1)) & 0xFF
        elif ftype == 4:
            for x in range(stride):
                a = int(row[x - bpp]) if x >= bpp else 0
                b = int(prev[x])
                c = int(prev[x - bpp]) if x >= bpp else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                row[x] = (int(row[x]) + pr) & 0xFF
        elif ftype != 0:
            raise ValueError(f'Unsupported PNG filter {ftype}')
        rows[y] = row

    out = np.zeros((h, w, 4), dtype=np.uint8)
    if color_type == 6:
        out = rows.reshape((h, w, 4))
    elif color_type == 2:
        out[:, :, :3] = rows.reshape((h, w, 3))
        out[:, :, 3] = 255
    elif color_type == 3:
        pal_rgba = np.zeros((len(palette), 4), dtype=np.uint8)
        for i, rgb in enumerate(palette):
            pal_rgba[i, :3] = list(rgb)
            pal_rgba[i, 3] = trns[i] if (trns is not None and i < len(trns)) else 255
        out = pal_rgba[rows]
    elif color_type == 0:
        out[:, :, 0] = out[:, :, 1] = out[:, :, 2] = rows
        out[:, :, 3] = 255
    elif color_type == 4:
        ga = rows.reshape((h, w, 2))
        out[:, :, 0] = out[:, :, 1] = out[:, :, 2] = ga[:, :, 0]
        out[:, :, 3] = ga[:, :, 1]
    return out


def write_png_rgba(path: Path, img: np.ndarray):
    h, w, c = img.shape
    assert c == 4 and img.dtype == np.uint8
    raw = bytearray()
    for y in range(h):
        raw.append(0)
        raw.extend(img[y].tobytes())
    compressed = zlib.compress(bytes(raw), level=9)

    def chunk(tag: bytes, data: bytes) -> bytes:
        crc = zlib.crc32(tag + data) & 0xFFFFFFFF
        return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', crc)

    ihdr = struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)
    png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', ihdr) + chunk(b'IDAT', compressed) + chunk(b'IEND', b'')
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(png)


# --- Vector silhouette of iconic Earth continents in normalized disc coords (nx, ny) in [-1, 1]^2 ---

def point_in_poly(nx, ny, pts):
    inside = np.zeros(np.broadcast_shapes(nx.shape, ny.shape), dtype=bool)
    n = len(pts)
    for i in range(n):
        x1, y1 = pts[i]
        x2, y2 = pts[(i + 1) % n]
        cond = ((y1 > ny) != (y2 > ny)) & (nx < (x2 - x1) * (ny - y1) / ((y2 - y1) + 1e-12) + x1)
        inside ^= cond
    return inside


# Atlantic view. Keep the Gulf of Mexico, Mediterranean and Gulf of Guinea
# open even at terminal scale. Coastlines run into the limb, not floating islands.
CONTINENTS = [
    # North America, Labrador, Florida, Mexico and the isthmus
    [(-1,-.78),(-.58,-.85),(-.46,-.73),(-.58,-.56),(-.44,-.50),(-.34,-.63),
     (-.22,-.45),(-.35,-.38),(-.29,-.33),(-.47,-.22),(-.53,-.09),(-.59,-.19),
     (-.73,-.15),(-.69,-.04),(-.54,.035),(-.47,.12),(-.57,.12),(-.82,-.045),(-1,-.16)],
    # Greenland
    [(-.49,-.92),(-.19,-1),(.015,-.90),(-.08,-.73),(-.24,-.61),(-.31,-.79)],
    # South America
    [(-.54,.10),(-.36,.06),(-.18,.135),(-.14,.21),(.015,.265),(-.035,.42),
     (-.12,.46),(-.17,.60),(-.34,.76),(-.37,.91),(-.46,.82),(-.44,.53),(-.56,.42),(-.64,.245)],
    # Scandinavia and Eurasia, with a stepped Mediterranean coast
    [(.14,-.59),(.31,-.87),(.47,-.89),(.42,-.71),(.54,-.78),(1,-.75),(1,-.12),
     (.85,-.035),(.70,-.22),(.55,-.25),(.50,-.35),(.43,-.33),(.46,-.24),
     (.32,-.35),(.24,-.34),(.18,-.23),(.045,-.23),(.06,-.34),(.16,-.38),
     (.12,-.46),(.34,-.56),(.30,-.65),(.24,-.54)],
    # British Isles
    [(.01,-.62),(.09,-.48),(-.035,-.455)],
    # Africa and the Horn
    [(.12,-.15),(.31,-.17),(.37,-.11),(.55,-.13),(.69,.10),(.80,.075),(.67,.255),
     (.62,.45),(.45,.68),(.35,.67),(.31,.46),(.34,.37),(.26,.20),(.065,.21),(-.02,.075),(.005,-.025)],
    [(.67,-.15),(.85,-.09),(.74,.006)],
    [(.72,.35),(.68,.54),(.61,.55),(.64,.43)],
]

def sample_earth_mask(size_w, size_h, cx, cy, radius, supersample=4):
    """Returns (land_alpha, rim_alpha, interior_alpha) in [0, 1] at crisp supersampled quality."""
    ys = np.arange(size_h, dtype=np.float64)[:, None]
    xs = np.arange(size_w, dtype=np.float64)[None, :]
    land_acc = np.zeros((size_h, size_w), dtype=np.float64)
    rim_acc = np.zeros((size_h, size_w), dtype=np.float64)
    inside_acc = np.zeros((size_h, size_w), dtype=np.float64)
    rim_thickness = max(1.25, radius * 0.105)
    inner_r = radius - rim_thickness

    offs = (np.arange(supersample) + 0.5) / supersample
    inv_ss2 = 1.0 / (supersample * supersample)
    for oy in offs:
        for ox in offs:
            dx = (xs + ox) - cx
            dy = (ys + oy) - cy
            dist = np.hypot(dx, dy)
            in_disc = dist <= inner_r
            in_rim = (dist > inner_r) & (dist <= radius)
            inside_acc += (dist <= radius)
            rim_acc += in_rim
            nx = dx / max(inner_r, 1e-6)
            ny = dy / max(inner_r, 1e-6)
            land = np.zeros_like(in_disc)
            for poly in CONTINENTS:
                land |= point_in_poly(nx, ny, poly)
            land_acc += (land & in_disc)

    return land_acc * inv_ss2, rim_acc * inv_ss2, inside_acc * inv_ss2


def blend_over(dst: np.ndarray, rgb, alpha: np.ndarray):
    a = np.clip(alpha, 0.0, 1.0)[:, :, None]
    col = np.array(rgb, dtype=np.float64)[None, None, :]
    dst[:, :, :3] = dst[:, :, :3] * (1.0 - a) + col * a


def make_insignia(orig_rgba: np.ndarray) -> np.ndarray:
    """64x64 armory wall emblem: seamless navy wall backing + crisp pure-white Super Earth emblem."""
    h, w, _ = orig_rgba.shape
    # Sample deep navy corner color from original insignia so wall seam stays invisible
    bg_rgb = orig_rgba[0, 16, :3].astype(np.float64)
    canvas = np.zeros((h, w, 4), dtype=np.float64)
    canvas[:, :, :3] = bg_rgb[None, None, :]
    canvas[:, :, 3] = 255.0

    yy, xx = np.mgrid[0:h, 0:w].astype(np.float64) + 0.5
    cx, cy = 32.0, 32.0
    r = np.hypot(xx - cx, yy - cy)

    # Subtle scanline texture & darker recessed disc behind white Earth so white pops crisply
    scan = np.where((np.arange(h) % 2) == 0, 1.0, 0.94)[:, None, None]
    canvas[:, :, :3] *= scan
    halo = np.clip((26.5 - r) / 5.0, 0.0, 1.0)
    blend_over(canvas, bg_rgb * 0.72, halo * 0.55)

    # Subtle corner tech dots matching original framing aesthetic
    for gx in range(3, 64, 8):
        for gy in range(3, 64, 8):
            if math.hypot(gx + 0.5 - cx, gy + 0.5 - cy) > 25.5:
                canvas[gy, gx, :3] = np.clip(bg_rgb * 1.45 + 14, 0, 255)

    # Fleet mark: swept wings, a navigation star and a keel chevron.
    x, y = np.abs(xx - cx), yy - cy
    for i in range(3):
        top = -8 + i * 5
        wing = (y >= top) & (y < top + 3) & (r >= 20) & (x + y - top <= 31 - 3*i)
        canvas[wing, :3] = (248, 252, 255)
    arc = np.clip(1.3 - np.abs(r - 22), 0, 1) * (np.abs(y) > 10) * (x > 6)
    blend_over(canvas, (210, 231, 250), arc)
    star = (x + np.abs(y + 24) <= 4.5) & ((x <= 1) | (np.abs(y + 24) <= 1) | (x + np.abs(y + 24) <= 3))
    keel = (x < 9) & (np.abs(y + x * .5 - 25) < 1.6)
    canvas[star | keel, :3] = (255, 213, 85)
    land, rim, inside = sample_earth_mask(w, h, cx, cy, radius=18, supersample=8)
    blend_over(canvas, (11, 33, 57), inside)
    blend_over(canvas, (255, 255, 255), land + rim)


    return np.clip(np.round(canvas), 0, 255).astype(np.uint8)


def make_stations(orig_rgba: np.ndarray) -> np.ndarray:
    """256x256 stations atlas: ONLY replace bottom-left 64x64 return-lift emblem [0:64, 192:256]."""
    out = orig_rgba.copy()
    tile = orig_rgba[192:256, 0:64].astype(np.float64)
    h, w, _ = tile.shape
    cx, cy = 32.0, 32.0
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float64) + 0.5
    r = np.hypot(xx - cx, yy - cy)

    # Keep the exact riveted deck-plate background outside r = 29.5
    floor_dark = np.array([45.0, 50.0, 57.0])
    in_medallion = np.clip((29.5 - r) / 1.2, 0.0, 1.0)
    blend_over(tile, floor_dark, in_medallion)

    # Segmented bearing scale surrounding the lift seal.
    angle = np.arctan2(yy - cy, xx - cx)
    ring = np.clip(1.6 - np.abs(r - 27), 0, 1)
    blend_over(tile, (219, 228, 239), ring * (np.abs(np.sin(4 * angle)) > .24))
    ticks = (r >= 22) & (r < 25) & (np.abs(np.sin(12 * angle)) < .36)
    tile[ticks, :3] = (157, 176, 192)
    cardinal = (r >= 21) & (r <= 28.5) & (np.minimum(np.abs(xx-cx), np.abs(yy-cy)) < 2)
    tile[cardinal, :3] = (255, 213, 85)
    land, rim, inside = sample_earth_mask(w, h, cx, cy, radius=19, supersample=8)
    blend_over(tile, (20, 34, 49), inside)
    blend_over(tile, (255, 255, 255), land + rim)


    out[192:256, 0:64] = np.clip(np.round(tile), 0, 255).astype(np.uint8)
    return out


def make_terminal(orig_rgba: np.ndarray, accent_rgb) -> np.ndarray:
    """64x64 terminal texture (eclipse/nav/comms): replace left-side planet orb with pure white Earth."""
    out = orig_rgba.astype(np.float64).copy()
    # Monitor left viewport interior region: x in [4..37], y in [8..32]
    # Sample monitor grid dark/cell colors from existing screen corner (4, 8) & (5, 8)
    dark_cell = orig_rgba[8, 4, :3].astype(np.float64)
    grid_line = orig_rgba[8, 3, :3].astype(np.float64)

    # Cleanly repaint the entire monitor left-viewport grid background [y=7..33, x=4..38]
    for y in range(7, 34):
        for x in range(4, 39):
            on_grid = ((x - 3) % 4 == 0) or ((y - 6) % 4 == 0)
            out[y, x, :3] = grid_line if on_grid else dark_cell

    # At 21 pixels, quantize partial coverage to preserve narrow channels.
    h, w, _ = out.shape
    land, rim, inside = sample_earth_mask(w, h, 21.5, 20, radius=10.5, supersample=8)
    blend_over(out, dark_cell * 0.6, inside)
    blend_over(out, (255, 255, 255), (land + rim - .23) / .54)


    # Symmetrical 4-corner reticle brackets in terminal accent color framing the white Earth
    acc = np.array(accent_rgb, dtype=np.float64)
    for bx, sx in ((10, -1), (33, 1)):
        for by, sy in ((9, -1), (30, 1)):
            out[by, bx, :3] = acc
            out[by, bx - sx, :3] = acc
            out[by - sy, bx, :3] = acc

    # Clean 2-line bottom-left telemetry status indicator (clear of reticle brackets)
    out[31, 5:8, :3] = (238, 245, 255)
    out[32, 5:9, :3] = acc * 0.85

    return np.clip(np.round(out), 0, 255).astype(np.uint8)


def make_bridge_screen_off() -> np.ndarray:
    """512x256 powered-off matte-obsidian giant display texture (default black screen)."""
    w, h = 512, 256
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float64)
    u = xx / (w - 1)
    v = yy / (h - 1)

    # Deep matte-black display surface (#06080c) with subtle realistic anti-glare sheen & edge bezel shadow
    base_r = np.full((h, w), 6.0)
    base_g = np.full((h, w), 8.0)
    base_b = np.full((h, w), 12.0)

    # Very subtle diagonal anti-glare glass reflection band (keeps it unmistakably black, never bright)
    diag = np.exp(-((u * 0.75 + v * 0.55 - 0.52) / 0.19) ** 2) * 5.0
    diag2 = np.exp(-((u * 0.75 + v * 0.55 - 0.68) / 0.055) ** 2) * 3.5

    # Ultra-faint dark CRT/OLED micro-scanlines & recessed edge shadow vignette
    scan = np.where((np.arange(h) % 2) == 0, 0.8, 0.0)[:, None]
    edge_x = np.minimum(u, 1.0 - u)
    edge_y = np.minimum(v, 1.0 - v)
    vig = np.clip(np.minimum(edge_x / 0.045, edge_y / 0.075), 0.25, 1.0)

    img = np.zeros((h, w, 4), dtype=np.uint8)
    img[:, :, 0] = np.clip(np.round((base_r + diag * 0.75 + diag2 * 0.75 + scan * 0.4) * vig), 2, 22).astype(np.uint8)
    img[:, :, 1] = np.clip(np.round((base_g + diag * 0.90 + diag2 * 0.95 + scan * 0.5) * vig), 3, 26).astype(np.uint8)
    img[:, :, 2] = np.clip(np.round((base_b + diag * 1.15 + diag2 * 1.25 + scan * 0.7) * vig), 5, 34).astype(np.uint8)
    img[:, :, 3] = 255

    # Crisp 2px dark inner glass bevel border
    img[0:2, :, :3] = (2, 3, 5)
    img[-2:, :, :3] = (14, 18, 24)
    img[:, 0:2, :3] = (3, 4, 6)
    img[:, -2:, :3] = (11, 14, 20)
    return img


def generate():
    with zipfile.ZipFile(R31_ZIP) as z:
        rp_bytes = z.read('Eclipse-R3.1/resources.zip')

    with zipfile.ZipFile(io.BytesIO(rp_bytes)) as rp:
        insignia_orig = read_png_rgba(rp.read('assets/eclipse/textures/block/insignia.png'))
        stations_orig = read_png_rgba(rp.read('assets/eclipse/textures/item/stations.png'))
        eclipse_orig = read_png_rgba(rp.read('assets/eclipse/textures/block/eclipse.png'))
        nav_orig = read_png_rgba(rp.read('assets/eclipse/textures/block/nav.png'))
        comms_orig = read_png_rgba(rp.read('assets/eclipse/textures/block/comms.png'))
        stem_json = json.loads(rp.read('assets/minecraft/blockstates/mushroom_stem.json').decode('utf-8'))

    # 1. pack.mcmeta (pack_format 34 = Minecraft 1.21.1)
    PACK_ROOT.mkdir(parents=True, exist_ok=True)
    (PACK_ROOT / 'pack.mcmeta').write_text(
        json.dumps({'pack': {'pack_format': 34, 'description': 'MyHD2 Super Earth White Emblems & Bridge Screen'}},
                   indent=2) + '\n',
        encoding='utf-8')

    # 2. White Earth emblem overrides
    tex_root = PACK_ROOT / 'assets/eclipse/textures'
    write_png_rgba(tex_root / 'block/insignia.png', make_insignia(insignia_orig))
    write_png_rgba(tex_root / 'item/stations.png', make_stations(stations_orig))
    write_png_rgba(tex_root / 'block/eclipse.png', make_terminal(eclipse_orig, (84, 235, 224)))
    write_png_rgba(tex_root / 'block/nav.png', make_terminal(nav_orig, (245, 198, 66)))
    write_png_rgba(tex_root / 'block/comms.png', make_terminal(comms_orig, (92, 185, 255)))

    # 3. Hide ONLY the old overhead globe y=270 variant (30, 82, 75) behind our tilted giant screen,
    #    keeping the armory wall globe y=90 (50, 78, 59) active with the new white Earth insignia!
    replaced = 0
    for rule in stem_json.get('multipart', []):
        ap = rule.get('apply', {})
        if isinstance(ap, dict) and ap.get('model') == 'eclipse:block/globe' and ap.get('y') == 270:
            ap['model'] = 'minecraft:block/gray_concrete'
            ap.pop('y', None)
            replaced += 1
    assert replaced == 1, f'Expected exactly 1 overhead globe y=270 rule, got {replaced}'
    bs_path = PACK_ROOT / 'assets/minecraft/blockstates/mushroom_stem.json'
    bs_path.parent.mkdir(parents=True, exist_ok=True)
    bs_path.write_text(json.dumps(stem_json, indent=2) + '\n', encoding='utf-8')

    # 4. Default black screen texture for the 3D downward-tilted overhead bridge display
    write_png_rgba(MISSION_TEX / 'bridge_screen_off.png', make_bridge_screen_off())
    print('Generated all 5 white-Earth deck textures, mushroom_stem blockstate, and bridge_screen_off.png!')


def check():
    expected = [
        (PACK_ROOT / 'assets/eclipse/textures/block/insignia.png', 64, 64),
        (PACK_ROOT / 'assets/eclipse/textures/item/stations.png', 256, 256),
        (PACK_ROOT / 'assets/eclipse/textures/block/eclipse.png', 64, 64),
        (PACK_ROOT / 'assets/eclipse/textures/block/nav.png', 64, 64),
        (PACK_ROOT / 'assets/eclipse/textures/block/comms.png', 64, 64),
        (MISSION_TEX / 'bridge_screen_off.png', 512, 256),
    ]
    for p, ew, eh in expected:
        assert p.is_file(), f'Missing {p}'
        img = read_png_rgba(p.read_bytes())
        assert img.shape == (eh, ew, 4), f'{p}: expected {(eh, ew, 4)}, got {img.shape}'
    bs = json.loads((PACK_ROOT / 'assets/minecraft/blockstates/mushroom_stem.json').read_text(encoding='utf-8'))
    globes = [r['apply'] for r in bs['multipart'] if isinstance(r.get('apply'), dict) and r['apply'].get('model') == 'eclipse:block/globe']
    assert len(globes) == 1 and globes[0].get('y') == 90, f'Expected only armory globe y=90, got {globes}'
    assert (PACK_ROOT / 'pack.mcmeta').is_file()
    print('deck_emblems --check PASSED (6 PNGs + mushroom_stem.json + pack.mcmeta)')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    args = parser.parse_args()
    if args.check:
        check()
    else:
        generate()
        check()
