"""Original sample-free deck return cues. Run with Python 3.12, scipy and soundfile.
Optional --preview DIR writes WAVs decoded from the actual game copies.
"""
import argparse
from pathlib import Path

import numpy as np
from scipy import signal
import soundfile as sf

RATE = 48_000
TAU = 2 * np.pi
SOUNDS = Path(__file__).resolve().parents[2] / 'src/main/resources/assets/hd2mission/sounds'


def ramp(x):
    return .5 - .5 * np.cos(np.pi * np.clip(x, 0, 1))


def band(rng, n, lo, hi):
    sos = signal.butter(3, [lo, hi], btype='bandpass', fs=RATE, output='sos')
    x = signal.sosfilt(sos, rng.standard_normal(n))
    return x / np.std(x)


def deck_reflections(x, rng):
    # Short hard-wall returns, then a diffuse, darker tail from the machinery bay.
    t = np.arange(round(.48 * RATE)) / RATE
    ir = band(rng, len(t), 175, 4350) * ramp((t - .018) / .025) * np.exp(-t * 13)
    ir *= .095 / np.linalg.norm(ir)
    for ms, gain in [(0, 1), (13, .14), (29, .113), (51, -.085), (88, .055)]:
        ir[48 * ms] += gain
    return signal.fftconvolve(x, ir)[:len(x)]


def lift():
    rng = np.random.default_rng(171901)
    t = np.arange(round(4.8 * RATE)) / RATE
    speed = ramp((t - .09) / .96) * ramp((4.42 - t) / 1.04)
    travel = np.cumsum(speed) / RATE
    rotation = TAU * (7.4 * t + 12.2 * travel + .015 * np.sin(15 * t))
    motor = (.29 * np.sin(4 * rotation) + .18 * np.sin(8 * rotation + .44 * np.sin(rotation))
             + .125 * np.sin(23 * rotation) + .044 * np.sin(47 * rotation))
    rails = (.21 * band(rng, len(t), 52, 192) + .118 * band(rng, len(t), 275, 832)
             + .055 * band(rng, len(t), 1050, 3900))
    x = np.sqrt(speed) * (motor + rails * (1 + .16 * np.sin(rotation)))
    x += .073 * np.sin(TAU * 60 * t) * ramp(t / .12) * ramp((4.47 - t) / .12)

    def strike(at, weight, pitch):
        start = round(at * RATE)
        n = min(len(x) - start, round(.38 * RATE))
        u = np.arange(n) / RATE
        impact = .63 * np.sin(TAU * 83 * pitch * u + 3.2 * (1 - np.exp(-42 * u))) * np.exp(-18 * u)
        for f, amp, loss in [(196, .38, 22), (461, .25, 16), (859, .19, 35), (2319, .085, 49)]:
            impact += amp * np.sin(TAU * f * pitch * u) * np.exp(-loss * u)
        impact += .56 * band(rng, n, 420, 6400) * np.exp(-62 * u)
        impact += .24 * band(rng, n, 108, 392) * np.exp(-26 * u)
        x[start:start+n] += weight * impact * ramp(u / .0014)

    # Two unlocking pins, paired rail seams spaced by *travel*, then the brake and lock.
    strike(.018, .95, .92)
    strike(.126, .56, 1.47)
    for seam in np.arange(.06, travel[-1], .263):
        at = np.searchsorted(travel, seam) / RATE
        strike(at, .36, 1 + rng.uniform(-.06, .06))
        strike(at + .042, .19, 1.32)
    x += .108 * band(rng, len(t), 1920, 6600) * ramp((t - 4.06) / .27) * ramp((4.57 - t) / .2)
    strike(4.397, 1.14, .74)
    strike(4.538, .85, 1.19)
    return deck_reflections(x, rng)


def sparks():
    rng = np.random.default_rng(171902)
    t = np.arange(round(2.1 * RATE)) / RATE
    jet = ramp((t - .012) / .055) * ramp((1.92 - t) / .48)
    flutter = 1 + .19 * np.sin(61 * t) + .13 * np.sin(97 * t + 1.4)
    x = jet * flutter * (.122 * band(rng, len(t), 2250, 9950)
                         + .095 * band(rng, len(t), 510, 1900)
                         + .071 * band(rng, len(t), 125, 308))
    # Twin ignition charges. Each grain gets its own transient and short metallic chirp.
    for at in (.016, .078):
        u = np.maximum(t - at, 0)
        x += ramp(u / .0018) * np.exp(-u * 22) * (
            .32 * band(rng, len(t), 135, 1460) + .51 * np.sin(TAU * 94 * u + 2 * (1 - np.exp(-100 * u))))
    for at in rng.uniform(.028, 2.015, 550):
        start = round(at * RATE)
        n = min(len(x) - start, int(.052 * RATE))
        u = np.arange(n) / RATE
        strength = rng.uniform(.08, 1.01) * (1 if at < 1.63 else (2.05 - at) / .42)
        f = rng.uniform(750, 8400)
        life = rng.uniform(.0006, .003)
        pop = rng.standard_normal(n) * 1.04 * np.exp(-u / .00135)
        ring = np.sin(TAU * f * u) * np.exp(-u / life)
        x[start:start+n] += strength * (pop + .33 * ring) * ramp(u / .00009)
    return deck_reflections(x, rng)


def export(name, source, headroom, preview):
    t = np.arange(len(source)) / RATE
    sos = signal.butter(2, [32, 12500], btype='bandpass', fs=RATE, output='sos')
    x = np.tanh(signal.sosfilt(sos, source) * 1.19)
    x *= ramp(t / .012) * ramp((t[-1] - t) / .079)
    x *= 10**(-headroom / 20) / np.max(np.abs(x))
    path = SOUNDS / (name + '.ogg')
    with sf.SoundFile(path, 'w', RATE, 1, subtype='VORBIS', compression_level=.32) as track:
        for i in range(0, len(x), 4096):
            track.write(x[i:i + 4096])
    y, rate = sf.read(path)
    assert rate == RATE and y.shape == x.shape and sf.info(path).subtype == 'VORBIS'
    assert np.isfinite(y).all() and max(abs(y[0]), abs(y[-1])) < .001
    peak = 20 * np.log10(np.max(np.abs(signal.resample_poly(y, 4, 1))))
    rms = 10 * np.log10(np.mean(y*y))
    assert peak < -4 and -30 < rms < -12
    print(f'{name} | {len(y)} frames | {len(y)/rate:.3f}s | {rate}Hz mono Vorbis | '
          f'true peak {peak:.2f} dBTP | RMS {rms:.2f} dBFS')
    if preview:
        preview.mkdir(parents=True, exist_ok=True)
        sf.write(preview / (name + '.wav'), y, RATE)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--preview', type=Path)
    args = parser.parse_args()
    export('return_lift', lift(), 8, args.preview)
    export('iron_sparks', sparks(), 8.5, args.preview)
