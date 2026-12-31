"""Original procedural Super Destroyer orbital cruise & FTL warp sound cues.
Zero external samples; 48 kHz mono Ogg Vorbis verified for headroom, loop continuity, and timing.

Run with Python 3.12 + numpy + scipy + soundfile (e.g. via uv --offline):
    uv run --offline --python 3.12 --with numpy --with scipy --with soundfile \
        mods/HD2Mission/tools/starmap/orbit_cues.py
"""
import argparse
from pathlib import Path

import numpy as np
from scipy import signal
import soundfile as sf

RATE = 48_000
TAU = 2.0 * np.pi
SOUNDS = Path(__file__).resolve().parents[2] / 'src/main/resources/assets/hd2mission/sounds'


def ramp(x):
    u = np.clip(x, 0.0, 1.0)
    return u * u * (3.0 - 2.0 * u)


def env_window(t, a, b, c, d):
    return ramp((t - a) / max(b - a, 1e-6)) * (1.0 - ramp((t - c) / max(d - c, 1e-6)))


def band(rng, n, lo, hi, order=3):
    sos = signal.butter(order, [lo, hi], btype='bandpass', fs=RATE, output='sos')
    x = signal.sosfilt(sos, rng.standard_normal(n))
    s = np.std(x)
    return x / s if s > 1e-9 else x


def lowpass(x, cutoff, order=3):
    sos = signal.butter(order, cutoff, btype='lowpass', fs=RATE, output='sos')
    return signal.sosfilt(sos, x)


def highpass(x, cutoff, order=2):
    sos = signal.butter(order, cutoff, btype='highpass', fs=RATE, output='sos')
    return signal.sosfilt(sos, x)


def periodic_band(rng, n, lo, hi):
    """Exact periodic FFT bandpass noise so sample[n-1] wraps seamlessly into sample[0]."""
    white = rng.standard_normal(n)
    spec = np.fft.rfft(white)
    freqs = np.fft.rfftfreq(n, 1.0 / RATE)
    mask = ramp((freqs - lo * 0.7) / max(lo * 0.6, 1.0)) * (1.0 - ramp((freqs - hi * 0.85) / max(hi * 0.45, 1.0)))
    mask[0] = 0.0
    y = np.fft.irfft(spec * mask, n=n)
    s = np.std(y)
    return y / s if s > 1e-9 else y


def bridge_reverb(x, rng, decay=9.5, wet=0.14):
    """Subtle heavy-bulkhead bridge / warship hull reflections."""
    n_ir = round(0.55 * RATE)
    t = np.arange(n_ir) / RATE
    ir = band(rng, n_ir, 140, 4200) * ramp((t - 0.014) / 0.024) * np.exp(-t * decay)
    ir *= wet / max(np.linalg.norm(ir), 1e-6)
    for ms, gain in [(0, 1.0), (17, 0.13), (38, 0.095), (67, -0.072), (112, 0.048)]:
        idx = int(ms * RATE / 1000)
        if idx < n_ir:
            ir[idx] += gain
    return signal.fftconvolve(x, ir)[:len(x)]


def sub_drop(t, t0, f_start, f_end, tau_pitch, tau_amp, gain=1.0):
    u = np.maximum(t - t0, 0.0)
    active = (t >= t0).astype(float)
    # Integral of f_end + (f_start - f_end) * exp(-u / tau_pitch)
    phase = TAU * (f_end * u + (f_start - f_end) * tau_pitch * (1.0 - np.exp(-u / tau_pitch)))
    env = ramp(u / 0.004) * np.exp(-u / tau_amp) * active
    return gain * (np.sin(phase) + 0.28 * np.sin(2.0 * phase) * np.exp(-u / (tau_amp * 0.45))) * env


def chime(t, t0, freq, dur=0.38, gain=0.18):
    u = np.maximum(t - t0, 0.0)
    active = (t >= t0).astype(float)
    env = ramp(u / 0.005) * np.exp(-u / (dur * 0.34)) * (1.0 - ramp((u - dur * 0.78) / (dur * 0.22))) * active
    tone = (np.sin(TAU * freq * u)
            + 0.32 * np.sin(TAU * freq * 2.0 * u) * np.exp(-u * 9.0)
            + 0.14 * np.sin(TAU * freq * 3.0 * u) * np.exp(-u * 16.0))
    return gain * tone * env


def warp_depart():
    """4.10s exact: Beats 1-3 [0.00, 4.10) — establish, 3-tier ignition + FTL charge, rupture boom + vacuum hush."""
    rng = np.random.default_rng(160101)
    n = round(4.10 * RATE)
    t = np.arange(n) / RATE
    x = np.zeros(n)

    # Beat 1 [0.00..1.50]: deep orbital void + warship reactor idle hum
    idle_env = ramp(t / 0.18) * (1.0 - ramp((t - 3.38) / 0.06))
    x += idle_env * (
        0.16 * np.sin(TAU * 38.0 * t)
        + 0.11 * np.sin(TAU * 57.0 * t + 0.4)
        + 0.065 * np.sin(TAU * 76.0 * t + 1.1)
        + 0.04 * band(rng, n, 180, 680)
    )
    # Subtle FTL lock confirm tone at start
    x += chime(t, 0.08, 523.25, 0.24, 0.09) + chime(t, 0.19, 659.25, 0.32, 0.11)

    # Beat 2 [1.50..3.40]: sequential 3-tier engine ignition (1.50 outer, 1.85 mid, 2.25 inner core)
    # Tier 0 (1.50s): 4 outer wingtip nozzles
    x += sub_drop(t, 1.50, 96.0, 44.0, 0.09, 0.22, 0.34)
    t0_env = env_window(t, 1.50, 1.72, 3.30, 3.39)
    x += t0_env * (0.14 * band(rng, n, 75, 340) + 0.08 * band(rng, n, 420, 1650))

    # Tier 1 (1.85s): 2 mid-flank nozzles
    x += sub_drop(t, 1.85, 84.0, 36.0, 0.11, 0.26, 0.42)
    t1_env = env_window(t, 1.85, 2.12, 3.30, 3.39)
    x += t1_env * (0.20 * band(rng, n, 60, 460) + 0.11 * band(rng, n, 600, 2600))

    # Tier 2 (2.25s): 4 inner core engines + accelerating Alcubierre warp-drive charge sweep
    x += sub_drop(t, 2.25, 76.0, 30.0, 0.14, 0.35, 0.54)
    core_env = env_window(t, 2.25, 2.75, 3.28, 3.39)
    x += core_env * (0.34 * band(rng, n, 45, 580) + 0.18 * band(rng, n, 750, 4200))

    # Rising Alcubierre harmonic charge + accelerating gravitational throb (1.65s -> 3.37s)
    u_ch = np.clip((t - 1.65) / (3.37 - 1.65), 0.0, 1.0)
    ch_env = env_window(t, 1.65, 2.15, 3.27, 3.38)
    # Exponentially rising turbine/warp carrier 95 Hz -> 690 Hz
    inst_f = 95.0 * (7.2 ** (u_ch ** 1.65))
    ph_ch = TAU * np.cumsum(inst_f) / RATE
    throb_f = 4.0 + 16.0 * (u_ch ** 2.0)
    throb = 0.72 + 0.28 * np.sin(TAU * np.cumsum(throb_f) / RATE)
    fm = 0.9 * (u_ch ** 1.4) * np.sin(ph_ch * 1.5)
    warp_charge = (
        0.24 * np.sin(ph_ch + fm)
        + 0.13 * np.sin(2.0 * ph_ch + 0.6 * fm)
        + 0.08 * np.sin(0.5 * ph_ch)
    ) * ch_env * throb * (0.35 + 0.85 * u_ch)
    x += warp_charge

    # Split-second pre-jump spacetime vacuum suck (3.24s -> 3.395s)
    u_suck = np.clip((t - 3.24) / 0.155, 0.0, 1.0)
    suck_env = ((t >= 3.24) & (t < 3.40)).astype(float) * (u_suck ** 2.2)
    suck_f = 240.0 + 1800.0 * (u_suck ** 2.4)
    x += suck_env * (0.24 * np.sin(TAU * np.cumsum(suck_f) / RATE) + 0.18 * band(rng, n, 900, 4800))

    # Beat 3 [3.40..4.10]: MASSIVE FTL rupture boom + downward Doppler plasma tear + vacuum hush
    u_boom = np.maximum(t - 3.40, 0.0)
    on_boom = (t >= 3.40).astype(float)
    # Seismic sub drop + softer spacetime crack + richer sub-bass whoosh tail
    x += sub_drop(t, 3.40, 138.0, 24.0, 0.08, 0.30, 1.30)
    x += sub_drop(t, 3.405, 62.0, 21.0, 0.13, 0.36, 0.88)
    crack = (0.46 * band(rng, n, 850, 5600) + 0.50 * band(rng, n, 160, 880)) * ramp(u_boom / 0.003) * np.exp(-u_boom * 15.0) * on_boom
    x += crack

    # Downward Doppler slipstream whoosh tearing into silence by 3.92s
    u_whoosh = np.clip((t - 3.40) / 0.50, 0.0, 1.0)
    whoosh_env = ramp(u_boom / 0.008) * np.exp(-u_boom * 6.0) * (1.0 - ramp((t - 3.82) / 0.14)) * on_boom
    doppler_f = 920.0 * (0.11 ** (u_whoosh ** 0.72))
    ph_dop = TAU * np.cumsum(doppler_f) / RATE
    x += whoosh_env * (
        0.52 * band(rng, n, 110, 2200)
        + 0.36 * np.sin(ph_dop + 1.4 * np.sin(ph_dop * 0.5))
        + 0.36 * band(rng, n, 32, 160)
    )

    # Clean silence floor 3.94..4.10s before the 4.10s camera cut
    x *= (1.0 - 0.94 * ramp((t - 3.86) / 0.16))
    return x


def warp_arrive():
    """4.90s exact: Beats 4-6 [4.10, 9.00] — empty space, inward precursor at 0.52s, emergence BWAAM at 1.20s, brake & settle."""
    rng = np.random.default_rng(160102)
    n = round(4.90 * RATE)
    t = np.arange(n) / RATE
    x = np.zeros(n)

    # Beat 4 [0.00..1.20] (canonical 4.10..5.30): hushed destination void + inward spacetime precursor (0.52..1.20)
    void_env = env_window(t, 0.0, 0.25, 4.45, 4.88)
    x += void_env * (0.045 * np.sin(TAU * 42.0 * t) + 0.022 * band(rng, n, 240, 950))

    # Inward-contracting spacetime precursor (0.52s -> 1.195s, converging right on 1.20s emergence!)
    u_pre = np.clip((t - 0.52) / 0.675, 0.0, 1.0)
    pre_on = ((t >= 0.52) & (t < 1.20)).astype(float)
    pre_env = pre_on * (u_pre ** 2.35)
    pre_f = 135.0 * (10.5 ** (u_pre ** 1.55))
    ph_pre = TAU * np.cumsum(pre_f) / RATE
    sub_pull = 30.0 + 48.0 * (u_pre ** 1.8)
    ph_pull = TAU * np.cumsum(sub_pull) / RATE
    x += pre_env * (
        0.34 * np.sin(ph_pre + 0.7 * np.sin(ph_pre * 2.0))
        + 0.28 * np.sin(ph_pull)
        + 0.26 * band(rng, n, 600, 3800) * (0.4 + 0.6 * u_pre)
    )

    # Beat 5 [1.20..2.50] (canonical 5.30..6.60): THUNDEROUS EMERGENCE BOOM + low brass arrival + inertial brake
    u_em = np.maximum(t - 1.20, 0.0)
    on_em = (t >= 1.20).astype(float)

    # Massive sub-bass impact + softer metallic space-fold snap so seismic BWAAM & brass dominate
    x += sub_drop(t, 1.20, 148.0, 25.0, 0.09, 0.45, 1.38)
    x += sub_drop(t, 1.208, 72.0, 22.0, 0.17, 0.65, 0.96)
    snap = (0.48 * band(rng, n, 950, 5800) + 0.44 * band(rng, n, 200, 980)) * ramp(u_em / 0.0025) * np.exp(-u_em * 17.0) * on_em
    x += snap

    # Monumental Super Destroyer low brass/warship arrival chord (D1/A1/D2: 36.7, 55.0, 73.4, 110.0 Hz)
    brass_env = ramp(u_em / 0.035) * np.exp(-u_em * 0.78) * (1.0 - ramp((t - 4.25) / 0.62)) * on_em
    brass = np.zeros(n)
    for f0, wt in [(36.71, 0.30), (55.0, 0.34), (73.42, 0.26), (110.0, 0.16)]:
        for det in (-0.0035, 0.0, 0.0035):
            ph = TAU * f0 * (1.0 + det) * u_em
            # Warm saw-brass stack with gentle saturation
            brass += (wt / 3.0) * (
                np.sin(ph) + 0.52 * np.sin(2.0 * ph) + 0.28 * np.sin(3.0 * ph)
                + 0.14 * np.sin(4.0 * ph) + 0.07 * np.sin(5.0 * ph)
            )
    brass = lowpass(np.tanh(brass * 1.45), 420.0, order=3)
    x += brass * brass_env * 0.68

    # Glancing hull armor light sweep (1.48..2.40s = canonical 5.58..6.50s)
    u_sw = np.clip((t - 1.48) / 0.92, 0.0, 1.0)
    sw_env = ((t >= 1.48) & (t <= 2.42)).astype(float) * np.sin(u_sw * np.pi)
    sw_f = 1650.0 * (0.28 ** u_sw)
    ph_sw = TAU * np.cumsum(sw_f) / RATE
    x += sw_env * (0.11 * np.sin(ph_sw) + 0.06 * np.sin(ph_sw * 1.5) + 0.08 * band(rng, n, 800, 3200))

    # Rapid engine inertial brake roar + turbine spool-down (1.28..2.55s)
    u_bk = np.clip((t - 1.28) / 1.25, 0.0, 1.0)
    bk_env = env_window(t, 1.24, 1.36, 2.05, 2.65)
    turb_f = 540.0 * (0.18 ** (u_bk ** 0.85))
    ph_tb = TAU * np.cumsum(turb_f) / RATE
    x += bk_env * (
        0.34 * band(rng, n, 55, 620)
        + 0.16 * band(rng, n, 650, 2800) * (1.0 - 0.65 * u_bk)
        + 0.16 * np.sin(ph_tb)
        + 0.09 * np.sin(2.0 * ph_tb)
    )
    # Heavy inertial hull brake shudder & magnetic lock settle (~1.95..2.35s)
    x += sub_drop(t, 1.96, 68.0, 29.0, 0.14, 0.34, 0.42)
    x += sub_drop(t, 2.18, 52.0, 26.0, 0.16, 0.38, 0.28)

    # Beat 6 [2.50..4.90]: calm imposing orbital station-keeping hum fading gently into bridge
    settle_env = env_window(t, 2.20, 2.75, 4.35, 4.88)
    x += settle_env * (
        0.16 * np.sin(TAU * 44.0 * t)
        + 0.11 * np.sin(TAU * 66.0 * t + 0.6)
        + 0.06 * np.sin(TAU * 88.0 * t + 1.2)
        + 0.055 * band(rng, n, 80, 360)
    )
    return bridge_reverb(x, rng, decay=7.5, wet=0.10)


def cruise_engage():
    """1.45s one-shot: crisp nav-course lock ping + heavy bridge maneuvering thruster ignition + ion spool-up."""
    rng = np.random.default_rng(160201)
    n = round(1.45 * RATE)
    t = np.arange(n) / RATE
    x = np.zeros(n)

    # Crisp tactical navigation course-lock dual chime
    x += chime(t, 0.018, 783.99, 0.22, 0.17)
    x += chime(t, 0.105, 1046.50, 0.32, 0.20)

    # Heavy bridge-deck lateral maneuvering thruster ignition kick
    x += sub_drop(t, 0.085, 102.0, 38.0, 0.11, 0.36, 0.72)
    x += (0.28 * band(rng, n, 70, 520) + 0.14 * band(rng, n, 600, 2400)) * ramp((t - 0.08) / 0.025) * np.exp(-np.maximum(t - 0.08, 0.0) * 5.2) * (t >= 0.08)

    # Smooth rising ion-thruster spool-up handing off into cruise loop
    u = np.clip((t - 0.12) / 1.25, 0.0, 1.0)
    sp_env = env_window(t, 0.12, 0.42, 1.12, 1.44)
    f_sp = 64.0 + 68.0 * (u ** 1.15)
    ph = TAU * np.cumsum(f_sp) / RATE
    x += sp_env * (
        0.22 * np.sin(ph)
        + 0.12 * np.sin(2.0 * ph)
        + 0.18 * band(rng, n, 55, 420)
        + 0.08 * band(rng, n, 480, 1800)
    )
    return bridge_reverb(x, rng, decay=11.0, wet=0.13)


def cruise_loop():
    """3.20s exact mathematically seamless loop: deep Super Destroyer orbital thruster bed + subtle bridge telemetry."""
    rng = np.random.default_rng(160202)
    dur = 3.20
    n = round(dur * RATE)
    t = np.arange(n) / RATE

    # All tonal frequencies are exact integer multiples of 1/3.20 Hz -> zero phase discontinuity at loop wrap!
    mod1 = 0.88 + 0.12 * np.sin(TAU * (2.0 / dur) * t)          # 2 cycles per loop
    mod2 = 0.91 + 0.09 * np.sin(TAU * (4.0 / dur) * t + 1.1)    # 4 cycles per loop
    tonal = (
        0.30 * np.sin(TAU * (128.0 / dur) * t) * mod1           # 40.0 Hz sub reactor
        + 0.22 * np.sin(TAU * (192.0 / dur) * t + 0.5) * mod2   # 60.0 Hz fifth hull hum
        + 0.14 * np.sin(TAU * (256.0 / dur) * t + 1.4) * mod1   # 80.0 Hz octave
        + 0.075 * np.sin(TAU * (384.0 / dur) * t + 2.2) * mod2  # 120.0 Hz turbine overtone
        + 0.040 * np.sin(TAU * (512.0 / dur) * t + 0.3)         # 160.0 Hz harmonic air
    )

    # Periodic FFT-filtered plasma thruster wash (100% seamless wrap!)
    rumble = 0.28 * periodic_band(rng, n, 48, 240) * mod1
    wash = 0.13 * periodic_band(rng, n, 260, 1150) * mod2
    air = 0.045 * periodic_band(rng, n, 1200, 3200) * mod1

    # Subtle bridge hologram telemetry pulse every 0.80s (4 exact periods per 3.20s loop)
    telem = np.zeros(n)
    for k in range(4):
        t0 = k * 0.80 + 0.14
        u = np.maximum(t - t0, 0.0)
        on = ((t >= t0) & (t < t0 + 0.22)).astype(float)
        telem += on * 0.032 * np.sin(TAU * 1175.0 * u) * ramp(u / 0.008) * np.exp(-u * 28.0)

    x = tonal + rumble + wash + air + telem
    # Periodic circular soft-limit & bandpass so loop seam has zero discontinuity!
    spec = np.fft.rfft(x)
    freqs = np.fft.rfftfreq(n, 1.0 / RATE)
    hp = ramp((freqs - 24.0) / 14.0)
    lp = 1.0 - ramp((freqs - 8500.0) / 3000.0)
    hp[0] = 0.0
    x = np.fft.irfft(spec * hp * lp, n=n)
    return x


def cruise_arrive():
    """1.65s one-shot: retro-thruster cutoff thud, orbital lock settle, and crisp tactical ready chime."""
    rng = np.random.default_rng(160203)
    n = round(1.65 * RATE)
    t = np.arange(n) / RATE
    x = np.zeros(n)

    # Retro-thruster brake thud + turbine spool-down
    x += sub_drop(t, 0.015, 88.0, 32.0, 0.12, 0.34, 0.68)
    u_dn = np.clip(t / 0.55, 0.0, 1.0)
    dn_env = ramp(t / 0.015) * (1.0 - ramp((t - 0.34) / 0.32))
    f_dn = 215.0 * (0.30 ** u_dn)
    ph_dn = TAU * np.cumsum(f_dn) / RATE
    x += dn_env * (
        0.16 * np.sin(ph_dn)
        + 0.22 * band(rng, n, 180, 1450) * np.exp(-t * 4.5)
        + 0.12 * band(rng, n, 1400, 4800) * np.exp(-t * 7.5)
    )

    # Structural magnetic lock settle
    x += sub_drop(t, 0.20, 56.0, 28.0, 0.14, 0.30, 0.34)

    # Uplifting Helldivers-style "orbit established / enter hellpod" two-tone confirmation chime
    x += chime(t, 0.28, 659.25, 0.36, 0.22)     # E5
    x += chime(t, 0.43, 987.77, 0.62, 0.28)     # B5
    x += chime(t, 0.435, 1318.51, 0.52, 0.11)   # E6 soft halo
    return bridge_reverb(x, rng, decay=9.5, wet=0.14)


def export(name, source, headroom_db, seamless=False, preview=None):
    t = np.arange(len(source)) / RATE
    if seamless:
        x = np.tanh(source * 1.12)
    else:
        sos = signal.butter(2, [26, 13500], btype='bandpass', fs=RATE, output='sos')
        x = np.tanh(signal.sosfilt(sos, source) * 1.18)
        x *= ramp(t / 0.010) * ramp((t[-1] - t) / 0.065)
    x -= np.mean(x)
    peak_raw = float(np.max(np.abs(x)))
    assert peak_raw > 1e-6, f'{name} is silent'
    x *= (10.0 ** (-headroom_db / 20.0)) / peak_raw

    path = SOUNDS / f'{name}.ogg'
    path.parent.mkdir(parents=True, exist_ok=True)
    with sf.SoundFile(path, 'w', RATE, 1, subtype='VORBIS', compression_level=0.38) as track:
        for i in range(0, len(x), 4096):
            track.write(x[i:i + 4096])

    y, rate = sf.read(path)
    assert rate == RATE and y.shape == x.shape and sf.info(path).subtype == 'VORBIS'
    assert np.isfinite(y).all()
    if seamless:
        seam = abs(float(y[-1] - y[0]))
        assert seam < 0.02, f'{name} loop seam too large: {seam}'
    else:
        assert max(abs(float(y[0])), abs(float(y[-1]))) < 0.005, f'{name} edge click'
    tp = 20.0 * np.log10(float(np.max(np.abs(signal.resample_poly(y, 4, 1)))))
    rms = 20.0 * np.log10(float(np.sqrt(np.mean(y * y))))
    assert tp < -2.0 and -32.0 < rms < -8.0, f'{name} bad levels tp={tp:.2f}, rms={rms:.2f}'
    print(f'{name:20s} | {len(y):6d} frames | {len(y)/rate:.2f}s | {path.stat().st_size:6d} B | '
          f'true peak {tp:+.2f} dBTP | RMS {rms:+.2f} dBFS' + (f' | seam={abs(y[-1]-y[0]):.5f}' if seamless else ''))
    if preview:
        preview.mkdir(parents=True, exist_ok=True)
        sf.write(preview / f'{name}.wav', y, RATE)


def check_existing():
    expected = {
        'orbit_warp_depart': (4.10, False),
        'orbit_warp_arrive': (4.90, False),
        'orbit_cruise_engage': (1.45, False),
        'orbit_cruise_loop': (3.20, True),
        'orbit_cruise_arrive': (1.65, False),
    }
    for name, (dur, seamless) in expected.items():
        path = SOUNDS / f'{name}.ogg'
        assert path.is_file(), f'Missing {path}'
        info = sf.info(path)
        y, rate = sf.read(path)
        assert rate == RATE and info.channels == 1 and info.subtype == 'VORBIS'
        assert abs(len(y) / rate - dur) < 0.01
        assert np.isfinite(y).all()
        if seamless:
            assert abs(float(y[-1] - y[0])) < 0.02
        print(f'[OK] {name}.ogg ({len(y)/rate:.2f}s, {path.stat().st_size} B)')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--preview', type=Path)
    args = parser.parse_args()
    if args.check:
        check_existing()
    else:
        export('orbit_warp_depart', warp_depart(), 4.5, seamless=False, preview=args.preview)
        export('orbit_warp_arrive', warp_arrive(), 4.5, seamless=False, preview=args.preview)
        export('orbit_cruise_engage', cruise_engage(), 6.0, seamless=False, preview=args.preview)
        export('orbit_cruise_loop', cruise_loop(), 10.5, seamless=True, preview=args.preview)
        export('orbit_cruise_arrive', cruise_arrive(), 6.0, seamless=False, preview=args.preview)
