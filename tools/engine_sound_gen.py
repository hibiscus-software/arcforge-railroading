#!/usr/bin/env python3
# Synthesises a diesel-electric locomotive's engine sounds: no recordings, only arithmetic.
#
#   python3 tools/engine_sound_gen.py [out_dir]
#
# Needs numpy and soundfile. Writes into src/main/resources/assets/arcforge_railroading/sounds/stock (or out_dir):
#   engine_run.ogg    the engine running: a loop, played from 0.6 of its speed at an idle to 1.71 in the last notch
#   engine_crank.ogg  the engine being started: five seconds, the starter's first two and a half and the engine picking
#                     up to its idle, fading at the end as the loop takes over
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
# The start is laid out as an EMD's is heard to go, its times and its tones measured off recordings of one being
# started (and squeezed: a real one's starter is in for four seconds or more):
# - the starter's solenoid and its pinion thrown into the ring gear: a hard clack;
# - the two starter motors turning the engine over at about 78 rpm: not a whine but a growl, a tone of some 120 Hz
#   and its multiples under a roar of gear and brush noise, surging once each turn as the engine comes round heavy
#   and round light, with the dull chuff of each cylinder's compression in it;
# - the first cylinders firing, a few and then more, each a thud by itself at that speed, and the engine picking up,
#   the starter's tone climbing with it;
# - the starter dropping out, its motors running down;
# - and the engine gathering itself up to its idle, a little past it, and back.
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
# How much of the running engine's sound is its exhaust's bark, its intake's roar and its blower's moan, against its
# exhaust's pulses.
BARK, ROAR, MOAN = 0.75, 0.32, 0.035
# How loud the game plays the loop at an idle, against the start (EngineSound's IDLE_VOLUME over its CRANK_VOLUME): the
# start ends as loud as that.
IDLE_VOLUME = 0.7
# The start: how fast the starter turns the engine, in rpm; when the cylinders begin to fire, when the starter drops
# out, and when the engine's at its idle, in seconds; and how long the whole is.
CRANK_RPM, CATCH, DROPOUT, IDLING, LENGTH = 78, 1.7, 2.5, 4.1, 5.0
# The starter motors' tone, in Hz for each rpm of the engine.
STARTER_TONE = 1.55


def spectrum_shape(n, tone):
    """The filters a firing goes through, as gains over the spectrum of n samples. `tone` scales every frequency: 1 for
    the loop, and what the loop is slowed to for a sound that's heard at its own speed."""
    f = np.fft.rfftfreq(n, 1 / RATE)
    f[0] = 1e-6
    # The pulse itself: smoothed above 250 Hz, no steady pressure, and little of what's too low to hear.
    pulse = 1 / (1 + 1j * f / (250 * tone)) ** 2 * (1j * f / 18) / (1 + 1j * f / 18) * f ** 2 / (f ** 2 + (45 * tone) ** 2)
    # The manifold and the stack ringing.
    ring = sum(gain / (1 + 1j * q * (f / (at * tone) - (at * tone) / f)) for at, q, gain in ((95, 3.0, 1.0), (182, 4.0, 0.75), (335, 3.5, 0.45), (610, 3.0, 0.2)))
    return f, pulse * (0.35 + ring)


def band(f, low, high, slope=0.35):
    """A band of the spectrum, its edges eased over `slope` of their own frequency."""
    rise = 1 / (1 + np.exp(-(f - low) / (slope * low)))
    fall = 1 / (1 + np.exp(np.minimum((f - high) / (slope * high), 60)))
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


def unit(x):
    return x / max(np.abs(x).max(), 1e-9)


def level(x):
    return np.sqrt(np.mean(x ** 2))


def engine(n, fired, random, tone, bark=BARK):
    """The engine's own noise from a train of firings: the exhaust's pulses, their bark, the intake's roar and the
    injectors' tick."""
    f, shape = spectrum_shape(n, tone)
    spectrum = np.fft.rfft(fired)
    exhaust = np.fft.irfft(spectrum * shape, n)
    # The bark: noise let out by each firing, dying in a hundredth of a second, in the exhaust's own band.
    burst = np.fft.irfft(spectrum * decay(n, 0.011 / tone), n)
    barked = np.fft.irfft(np.fft.rfft(random.standard_normal(n) * burst) * band(f, 260 * tone, 2300 * tone), n)
    # The tick: sharper, higher and much quieter.
    tick = np.fft.irfft(spectrum * decay(n, 0.003 / tone), n)
    ticked = np.fft.irfft(np.fft.rfft(random.standard_normal(n) * tick) * band(f, 2200 * tone, 5200 * tone), n)
    # The intake's roar: low noise, throbbing with the firings.
    throb = np.fft.irfft(spectrum * decay(n, 0.006 / tone), n)
    roar = np.fft.irfft(np.fft.rfft(random.standard_normal(n) * (0.6 + 0.4 * throb / max(throb.max(), 1e-9))) * band(f, 70 * tone, 900 * tone) / np.sqrt(f / (100 * tone) + 1), n)
    return unit(exhaust) + bark * unit(barked) + 0.07 * unit(ticked) + ROAR * unit(roar)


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
    firing = 12 * LOOP_RPM / 60
    # The blower's moan: its lobes pass at the firing rate, and what's heard is that rate's fourth, sixth and eighth
    # multiples, wavering with each turn.
    waver = 1 + 0.25 * np.sin(2 * np.pi * (LOOP_RPM / 60) * t + 1.0)
    moan = sum(gain * np.sin(2 * np.pi * multiple * firing * t + phase) for multiple, gain, phase in ((4, 1.0, 0.3), (6, 0.6, 1.9), (8, 0.3, 4.1)))
    sound = finish(sound + MOAN * waver * moan)
    # The loop's ends meet where it's quietest: the place it crosses nothing most gently.
    quiet = np.abs(sound) + np.abs(np.roll(sound, -1) - sound) + np.abs(sound - np.roll(sound, 1))
    return np.roll(sound, -int(np.argmin(quiet)))


def crank(random, loop_level):
    n = int(LENGTH * RATE)
    padded = n + RATE // 2
    t = np.arange(padded) / RATE
    tone = IDLE_RPM / LOOP_RPM
    f = np.fft.rfftfreq(padded, 1 / RATE)
    f[0] = 1e-6

    def eased(x):
        x = np.clip(x, 0, 1)
        return 3 * x ** 2 - 2 * x ** 3

    # How fast the engine turns, in rpm: up to the starter's speed in a quarter of a second and held there; from the
    # first firings up to its idle, slowly at first; a little past it, and back.
    rpm = CRANK_RPM * (1 - np.exp(-np.maximum(t - 0.08, 0) / 0.08))
    rpm = rpm + (IDLE_RPM - CRANK_RPM) * eased((t - CATCH) / (IDLING - CATCH)) + 14 * np.sin(np.pi * np.clip((t - IDLING + 0.3) / 0.9, 0, 1)) ** 2
    # While only the starter turns it, it comes round heavy and round light once a turn, and each compression drags.
    turns = np.cumsum(rpm / 60) / RATE
    starter_only = 1 - np.clip((t - CATCH - 0.1) / 0.7, 0, 1)
    rpm = rpm * (1 - starter_only * (0.07 * np.cos(2 * np.pi * turns + 0.6) + 0.025 * np.cos(2 * np.pi * 12 * turns)))
    turns = np.cumsum(rpm / 60) / RATE

    # Every compression chuffs; a cylinder fires on it or doesn't, more of them as it catches.
    strength = 1 + 0.13 * random.standard_normal(12)
    fired, thumped = np.zeros(padded), np.zeros(padded)
    for k in range(int(turns[n - 1]) + 1):
        for cylinder, share in enumerate(FIRING):
            at = np.searchsorted(turns, k + share)
            if at >= n:
                continue
            when = at / RATE
            chance = np.clip((when - CATCH) / 0.9, 0, 1) ** 1.3
            if random.random() < chance:
                # The first ones are rough: stronger and less even.
                rough = np.clip((3.4 - when) / 1.2, 0, 1)
                place(fired, at, strength[cylinder] * (1 + 0.3 * rough) * (1 + (0.06 + 0.3 * rough) * random.standard_normal()))
            elif when > 0.12:
                place(thumped, at, 1 + 0.15 * random.standard_normal())
    firing = engine(padded, fired, random, tone, bark=BARK * 1.2)
    # The blower's moan, coming in with the engine's speed.
    moan = sum(gain * np.sin(2 * np.pi * multiple * 12 * turns + phase) for multiple, gain, phase in ((4, 1.0, 0.3), (6, 0.6, 1.9), (8, 0.3, 4.1)))
    firing = firing + MOAN * (rpm / IDLE_RPM) ** 2 * (1 + 0.25 * np.sin(2 * np.pi * turns + 1.0)) * moan
    # A compression with no fire in it: a dull thump, and the air chuffing out of the blower.
    thump = np.fft.irfft(np.fft.rfft(thumped) * (1 / (1 + 1j * f / 110) ** 2) * (1j * f / 30) / (1 + 1j * f / 30)
                         * (1 + 1.5 / (1 + 3j * (f / 62 - 62 / f))), padded)
    chuff_burst = np.fft.irfft(np.fft.rfft(thumped) * decay(padded, 0.022), padded)
    chuff = np.fft.irfft(np.fft.rfft(random.standard_normal(padded) * chuff_burst) * band(f, 180, 950), padded)

    # The starter motors. Engaged, they turn with the engine through their gearing; thrown out, they run down by
    # themselves. Their tone and its multiples, never quite steady; and over it, not quite as loud, the roar of their
    # gears and brushes, which is what's between 120 and 800 Hz and a tenth as much from there to 4,500, rough with the
    # tone's own beat. Both surge with each turn of the engine, labouring as it comes round heavy.
    engaged = np.clip((t - 0.07) / 0.03, 0, 1) * np.clip((DROPOUT - t) / 0.05, 0, 1)
    after = np.maximum(t - DROPOUT, 0)
    speed = np.where(t < DROPOUT, rpm, rpm[int(DROPOUT * RATE)] * np.exp(-after / 1.6))
    wander = np.fft.irfft(np.fft.rfft(random.standard_normal(padded)) * band(f, 2, 14), padded)
    pitch = STARTER_TONE * speed * (1 + 0.012 * unit(wander))
    phase = 2 * np.pi * np.cumsum(pitch) / RATE
    tones = np.sin(phase) + 0.6 * np.sin(2 * phase + 0.7) + 0.45 * np.sin(3 * phase + 2.1) + 0.25 * np.sin(4 * phase + 0.4) + 0.15 * np.sin(6 * phase + 1.3)
    gears = 0.05 * (np.sin(30.1 * phase) + 0.8 * np.sin(36.4 * phase + 1.0) + 0.6 * np.sin(39.5 * phase + 2.0))
    labour = (1 + starter_only * 0.35 * np.cos(2 * np.pi * turns + 0.6)) * (1 + 0.1 * np.sin(2 * np.pi * 5.6 * t))
    rough = 0.55 + 0.45 * np.maximum(np.sin(phase), 0) ** 2
    growl = np.fft.irfft(np.fft.rfft(random.standard_normal(padded) * rough) * (band(f, 120, 800, 0.25) + 0.1 * band(f, 800, 4500, 0.3)), padded)
    cranking = slice(int(0.4 * RATE), int(CATCH * RATE))
    whole = engaged * labour * ((tones + gears) / level(tones[cranking]) + 0.75 * growl / level(growl[cranking]))
    # Run down, the motors are only their tone, dying away.
    whole = whole + 0.3 * (t >= DROPOUT) * np.exp(-after / 0.5) * tones / level(tones[cranking])

    # The pinion thrown into the ring gear, and out of it again: a clunk and a hard clack.
    def struck(at, hardness):
        since = np.maximum(t - at, 0)
        on = t >= at
        thud = on * (np.sin(2 * np.pi * 74 * since) * np.exp(-since / 0.045) + 0.5 * np.sin(2 * np.pi * 410 * since) * np.exp(-since / 0.012))
        clack = np.fft.irfft(np.fft.rfft(random.standard_normal(padded) * on * np.exp(-since / (0.006 * hardness))) * band(f, 900, 7000), padded)
        return unit(thud) + 1.4 * hardness * unit(clack)

    # Mixed against what the starter makes, the engine at its idle being as loud as that; the clack three times it.
    idling = slice(int((IDLING + 0.2) * RATE), n)
    sound = (whole / level(whole[cranking]) + 0.45 * thump / level(thump[cranking]) + 0.25 * chuff / level(chuff[cranking])
             + 1.0 * firing / level(firing[idling]) + 1.5 * struck(0.04, 1.0) + 0.5 * struck(DROPOUT, 0.6))[:n]
    # As loud at its end as the loop is at an idle, its peaks rounded off under full, no click at its start, and fading
    # under the loop as that comes in.
    sound = sound * IDLE_VOLUME * loop_level / level(sound[idling])
    sound = 0.95 * np.tanh(sound / 0.95)
    ease = int(0.004 * RATE)
    sound[:ease] *= np.linspace(0, 1, ease)
    fade = int(0.7 * RATE)
    sound[n - fade:] *= 0.5 + 0.5 * np.cos(np.pi * np.arange(fade) / fade)
    return sound


def finish(sound):
    """Rounds a sound's peaks off, as loud things are, and brings it up to just under full."""
    sound = sound / np.abs(sound).max()
    sound = np.tanh(2.6 * sound) / np.tanh(2.6)
    return 0.92 * sound / np.abs(sound).max()


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent / "src/main/resources/assets/arcforge_railroading/sounds/stock"
    out.mkdir(parents=True, exist_ok=True)
    random = np.random.default_rng(645)
    running = run_loop(random)
    cranking = crank(random, level(running))
    for name, sound in (("engine_run", running), ("engine_crank", cranking)):
        sf.write(out / f"{name}.ogg", sound.astype(np.float32), RATE, format="OGG", subtype="VORBIS")
        print(f"{name}.ogg: {len(sound) / RATE:.3f} s, peak {np.abs(sound).max():.2f}, level {level(sound):.3f}")


if __name__ == "__main__":
    main()
