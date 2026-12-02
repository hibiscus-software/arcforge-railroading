#!/usr/bin/env python3
# Synthesises a diesel-electric locomotive's engine sounds: no recordings, only arithmetic.
#
#   python3 tools/engine_sound_gen.py [out_dir]
#
# Needs numpy and soundfile. Writes into src/main/resources/assets/arcforge_railroading/sounds/stock (or out_dir):
#   engine_run.ogg    the engine running: a loop, played from 0.6 of its speed at an idle to 1.71 in the last notch
#   engine_crank.ogg  the engine being started: three seconds, and a tail that fades as the loop takes over
#
# The engine is an EMD 12-645E, the MP15DC's: a two-stroke V12 with a Roots blower. Every cylinder fires every turn, so
# twelve times a turn; its banks are 45 degrees apart on cranks 60 apart, so the firings come in pairs, 45 degrees and
# then 15, and it's that limp that makes an EMD sound as it does. Each firing is a pulse of pressure down the exhaust,
# which rings in the manifold and the stack, and a bark of noise with it; over them the blower moans, the intake
# roars and the injectors tick.
#
# The loop is the engine at 525 rpm, so that slowed to 0.6 it's the 315 rpm it idles at and at 1.71 the 900 of the last
# notch. It's 32 turns long, a whole number, and everything in it is made round the loop (the filtering is done on its
# spectrum), so its end runs into its start.
#
# The start is: the starter's pinion thrown in; the starter motors whining as they bring the engine up to about 85 rpm,
# its cylinders' compression thumping and dragging at them; the first cylinders firing, a few and then more; the
# starter dropping out; and the engine picking up to its idle.
import sys
from pathlib import Path

import numpy as np
import soundfile as sf

RATE = 44100
# Where the cylinders fire in a turn, as shares of it: each bank's six, 60 degrees apart, the second bank 45 behind.
FIRING = sorted([(60 * i) / 360 for i in range(6)] + [(60 * i + 45) / 360 for i in range(6)])
LOOP_RPM = 525
LOOP_TURNS = 32
IDLE_RPM = 315


def spectrum_shape(n, tone):
    """The filters a firing goes through, as gains over the spectrum of n samples. `tone` scales every frequency: 1 for
    the loop, and what the loop is slowed to for a sound that's heard at its own speed."""
    f = np.fft.rfftfreq(n, 1 / RATE)
    f[0] = 1e-6
    # The pulse itself: smoothed above 250 Hz, and no steady pressure.
    pulse = 1 / (1 + 1j * f / (250 * tone)) ** 2 * (1j * f / 18) / (1 + 1j * f / 18)
    # The manifold and the stack ringing.
    ring = sum(gain / (1 + 1j * q * (f / (at * tone) - (at * tone) / f)) for at, q, gain in ((95, 3.0, 1.0), (182, 4.0, 0.75), (335, 3.5, 0.45), (610, 3.0, 0.2)))
    return f, pulse * (0.35 + ring)


def band(f, low, high, slope=0.35):
    """A band of the spectrum, its edges eased over `slope` of their own frequency."""
    rise = 1 / (1 + np.exp(-(f - low) / (slope * low)))
    fall = 1 / (1 + np.exp((f - high) / (slope * high)))
    return rise * fall


def place(train, at, amount):
    """Adds an impulse to a train of samples at a time in samples that needn't be a whole one, wrapping round its end."""
    i = int(np.floor(at))
    part = at - i
    train[i % len(train)] += amount * (1 - part)
    train[(i + 1) % len(train)] += amount * part


def decay(n, seconds):
    """A burst's dying away, as the spectrum to multiply a train of impulses by: each becomes exp(-t / seconds)."""
    kernel = np.zeros(n)
    length = min(n, int(seconds * RATE * 8))
    kernel[:length] = np.exp(-np.arange(length) / (seconds * RATE))
    return np.fft.rfft(kernel)


def engine(n, fired, random, tone, bark=1.0):
    """The engine's own noise from a train of firings: the exhaust's pulses, their bark and the injectors' tick."""
    f, shape = spectrum_shape(n, tone)
    spectrum = np.fft.rfft(fired)
    exhaust = np.fft.irfft(spectrum * shape, n)
    # The bark: noise let out by each firing, dying in a hundredth of a second, in the exhaust's own band.
    burst = np.fft.irfft(spectrum * decay(n, 0.011 / tone), n)
    barked = np.fft.irfft(np.fft.rfft(random.standard_normal(n) * burst) * band(f, 260 * tone, 2300 * tone), n)
    # The tick: sharper, higher and much quieter.
    tick = np.fft.irfft(spectrum * decay(n, 0.003 / tone), n)
    ticked = np.fft.irfft(np.fft.rfft(random.standard_normal(n) * tick) * band(f, 2200 * tone, 5200 * tone), n)
    return exhaust / np.abs(exhaust).max() + bark * 0.5 * barked / np.abs(barked).max() + 0.07 * ticked / np.abs(ticked).max()


def run_loop(random):
    turn = RATE * 60 / LOOP_RPM
    n = int(round(turn * LOOP_TURNS))
    # Each cylinder a little stronger or weaker than the rest, each firing a little off that, and never quite on time.
    strength = 1 + 0.13 * random.standard_normal(12)
    fired = np.zeros(n)
    for k in range(LOOP_TURNS):
        for cylinder, share in enumerate(FIRING):
            place(fired, (k + share) * turn + random.normal(0, 0.00025 * RATE), strength[cylinder] * (1 + 0.06 * random.standard_normal()))
    sound = engine(n, fired, random, 1.0)
    t = np.arange(n) / RATE
    f = np.fft.rfftfreq(n, 1 / RATE)
    f[0] = 1e-6
    firing = 12 * LOOP_RPM / 60
    # The blower's moan: its lobes pass at the firing rate, and what's heard is that rate's fourth, sixth and eighth
    # multiples, wavering with each turn.
    waver = 1 + 0.25 * np.sin(2 * np.pi * (LOOP_RPM / 60) * t + 1.0)
    moan = sum(gain * np.sin(2 * np.pi * multiple * firing * t + phase) for multiple, gain, phase in ((4, 1.0, 0.3), (6, 0.6, 1.9), (8, 0.3, 4.1)))
    # The intake's roar: low noise, throbbing with the firings.
    throb = np.fft.irfft(np.fft.rfft(fired) * decay(n, 0.006), n)
    roar = np.fft.irfft(np.fft.rfft(random.standard_normal(n) * (0.6 + 0.4 * throb / throb.max())) * band(f, 70, 900) / np.sqrt(f / 100 + 1), n)
    sound = finish(sound + 0.035 * waver * moan + 0.22 * roar / np.abs(roar).max())
    # The loop's ends meet where it's quietest: the place it crosses nothing most gently.
    quiet = np.abs(sound) + np.abs(np.roll(sound, -1) - sound) + np.abs(sound - np.roll(sound, 1))
    return np.roll(sound, -int(np.argmin(quiet)))


def crank(random, loop_level):
    seconds, tail = 3.0, 0.4
    n = int((seconds + tail) * RATE)
    padded = n + RATE // 2
    t = np.arange(padded) / RATE
    tone = IDLE_RPM / LOOP_RPM
    # How fast the engine turns, in rpm: up to 85 on the starter in half a second, held there, and from 1.6 s, as its
    # cylinders catch, up past its idle and back to it.
    rpm = 85 * (1 - np.exp(-np.maximum(t - 0.1, 0) / 0.16))
    catch = np.clip((t - 1.6) / 1.25, 0, 1)
    rpm = rpm + (IDLE_RPM - 85) * (3 * catch ** 2 - 2 * catch ** 3) + 22 * np.sin(np.pi * np.clip((t - 2.5) / 0.7, 0, 1)) ** 2
    # Each compression drags at it while only the starter turns it.
    turns = np.cumsum(rpm / 60) / RATE
    starter_only = 1 - np.clip((t - 1.7) / 0.6, 0, 1)
    rpm = rpm * (1 - 0.07 * starter_only * np.cos(2 * np.pi * 12 * turns))
    turns = np.cumsum(rpm / 60) / RATE

    # Every compression thumps; a cylinder fires on it or doesn't, more of them as it catches.
    strength = 1 + 0.13 * random.standard_normal(12)
    fired, thumped = np.zeros(padded), np.zeros(padded)
    for k in range(int(turns[n - 1]) + 1):
        for cylinder, share in enumerate(FIRING):
            at = np.searchsorted(turns, k + share)
            if at >= n:
                continue
            when = at / RATE
            chance = np.clip((when - 1.55) / 0.8, 0, 1) ** 1.5
            if random.random() < chance:
                # The first ones are rough: stronger and less even.
                place(fired, at, strength[cylinder] * (1 + (0.35 if when < 2.4 else 0.06) * random.standard_normal()))
            elif when > 0.12:
                place(thumped, at, 1 + 0.15 * random.standard_normal())
    firing = engine(padded, fired, random, tone, bark=1.3) if fired.any() else np.zeros(padded)
    f = np.fft.rfftfreq(padded, 1 / RATE)
    f[0] = 1e-6
    # A compression with no fire in it: a dull thump, and the air chuffing out of the blower.
    thump = np.fft.irfft(np.fft.rfft(thumped) * (1 / (1 + 1j * f / 110) ** 2) * (1j * f / 30) / (1 + 1j * f / 30)
                         * (1 + 1.5 / (1 + 3j * (f / 62 - 62 / f))), padded)
    chuff_burst = np.fft.irfft(np.fft.rfft(thumped) * decay(padded, 0.022), padded)
    chuff = np.fft.irfft(np.fft.rfft(random.standard_normal(padded) * chuff_burst) * band(f, 180, 950), padded)

    # The starter motors: their whine follows the engine's speed, through their gearing, and they labour at each
    # compression. In from the moment the pinion's home until the engine's firing well enough to throw the pinion out,
    # at about 150 rpm.
    on = np.clip((t - 0.09) / 0.05, 0, 1) * np.clip((2.15 - t) / 0.12, 0, 1)
    pitch = 3.0 * rpm + 18
    phase = 2 * np.pi * np.cumsum(pitch) / RATE
    labour = 1 - 0.3 * starter_only * (0.5 + 0.5 * np.cos(2 * np.pi * 12 * turns))
    whine = (np.sin(phase) + 0.55 * np.sin(2 * phase + 0.7) + 0.3 * np.sin(3 * phase + 2.1) + 0.14 * np.sin(5 * phase + 0.4)) * labour
    brushes = np.fft.irfft(np.fft.rfft(random.standard_normal(padded)) * band(f, 900, 3400), padded)
    starter = on * (whine / np.abs(whine).max() + 0.35 * labour * brushes / np.abs(brushes).max())

    # The pinion thrown into the ring gear: a clunk and a click.
    since = np.maximum(t - 0.03, 0)
    struck = (t >= 0.03) * (np.sin(2 * np.pi * 74 * since) * np.exp(-since / 0.045) + 0.5 * np.sin(2 * np.pi * 410 * since) * np.exp(-since / 0.012))
    click_burst = (t >= 0.03) * np.exp(-since / 0.004)
    click = np.fft.irfft(np.fft.rfft(random.standard_normal(padded) * click_burst) * band(f, 1800, 6500), padded)

    def unit(x):
        return x / max(np.abs(x).max(), 1e-9)

    sound = 1.0 * unit(firing) + 0.32 * unit(thump) + 0.2 * unit(chuff) + 0.3 * starter + 0.55 * unit(struck) + 0.25 * unit(click)
    sound = finish(sound[:n], loop=False)
    # Running at the end of its three seconds as loud as the loop is at an idle (the game plays the loop there at 0.45
    # of its volume, and this at 0.9), and fading under the loop as that comes in.
    last = np.sqrt(np.mean(sound[int(2.75 * RATE):int(3.0 * RATE)] ** 2))
    sound *= min(1.0, 0.5 * loop_level / last)
    fade = np.ones(n)
    fade[int(seconds * RATE):] = 0.5 + 0.5 * np.cos(np.pi * np.arange(n - int(seconds * RATE)) / (n - int(seconds * RATE)))
    return sound * fade


def finish(sound, loop=True):
    """Rounds a sound's peaks off a little, as loud things are, and brings it up to just under full."""
    sound = sound / np.abs(sound).max()
    sound = np.tanh(1.6 * sound) / np.tanh(1.6)
    if not loop:
        # No click at the start.
        ease = min(len(sound), int(0.004 * RATE))
        sound[:ease] *= np.linspace(0, 1, ease)
    return 0.89 * sound / np.abs(sound).max()


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent / "src/main/resources/assets/arcforge_railroading/sounds/stock"
    out.mkdir(parents=True, exist_ok=True)
    random = np.random.default_rng(645)
    running = run_loop(random)
    level = np.sqrt(np.mean(running ** 2))
    cranking = crank(random, level)
    for name, sound in (("engine_run", running), ("engine_crank", cranking)):
        sf.write(out / f"{name}.ogg", sound.astype(np.float32), RATE, format="OGG", subtype="VORBIS")
        print(f"{name}.ogg: {len(sound) / RATE:.3f} s, peak {np.abs(sound).max():.2f}, level {np.sqrt(np.mean(sound ** 2)):.3f}")


if __name__ == "__main__":
    main()
