"""Resample the same spherical mineral fields as the chart, for the much closer flyby."""
from functools import lru_cache
from pathlib import Path
import sys, zlib

MOD = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(MOD / 'tools/starmap'))
import planet_textures as chart

def bake(check):
    scale = 6
    width, height = chart.W * scale, chart.H * scale
    chart.lattice = lru_cache(maxsize=32768)(chart.lattice)
    for skin in ('basalt', 'ember'):
        pixels = []
        for j in range(height):
            for i in range(width):
                p = chart.surface((i+.5)/scale-.5, (j+.5)/scale-.5)
                pixels.append(chart.mineral(p, skin))
        image = chart.png(width, height, pixels)
        target = MOD / 'src/main/resources/assets/hd2mission/launch' / (skin+'.png')
        if check:
            raw = target.read_bytes()
            assert image[:33] == raw[:33] and zlib.decompress(image[41:]) == zlib.decompress(raw[41:])
        else:
            target.write_bytes(image)
        print(skin, width, height, len(image), flush=True)

if __name__ == '__main__':
    bake('--check' in sys.argv)
