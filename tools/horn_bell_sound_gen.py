#!/usr/bin/env python3
# Synthesises a diesel locomotive's air horn and its bell: no recordings, only arithmetic.
#
#   python3 tools/horn_bell_sound_gen.py [out_dir]
#
# Needs numpy and soundfile, and engine_sound_gen.py beside it, whose tools it borrows. Writes into
# src/main/resources/assets/arcforge_railroading/sounds/stock (or out_dir):
#   horn_start.ogg  the horn coming on: six tenths of a second, its chimes speaking one after another and climbing to
#                   their notes, fading at the end as the loop takes over
#   horn.ogg        the horn held: a loop of its chord, three seconds
#   horn_end.ogg    the horn let go: the chord sagging and dying as the air runs out of it, and its echo coming back
#   bell.ogg        the bell ringing: a loop of eight strikes, two and a half a second
#
# The horn is a five-chime air horn tuned as a Nathan K5LA is: D sharp, F sharp, G sharp, B and the D sharp above, a B
# major sixth. Each chime is a diaphragm that air sets slapping at the throat of a short horn: it lets the air
# through in puffs, so its note has every multiple of itself in it, all in step, and the horn, which is too short to
# carry its own note well, throws the multiples from five hundred Hz to three thousand hardest: as much blare as
# note. It's never quite steady, with the hiss of the air over it. Five of them at that loudness are more than
# the air or an ear carries cleanly, so the chord is rough with the tones between its notes. The harder the air blows
# the brighter it is, so coming on it starts dull and a little flat, the chimes speaking one after another over a
# tenth of a second, and let go it sags the same way. Heard in the open it comes back off the ground and whatever
# stands near, a few hundredths of a second late, all the time it sounds, and off the country round after it stops. The game plays the start, brings the loop in under its last
# fifth of a second and holds it, and when the horn's let go fades the loop under the end (the client's HornSound).
#
# The bell is a locomotive's: a bronze bell a foot across, rung by an air ringer that throws its clapper two and a
# half times a second. A struck bell rings in its own partials, none a multiple of another, the low ones long and the
# high ones short, each a pair of tones a hair apart that beat against each other; and the clapper's knock is in it.
# Each strike finds the bell still ringing from the last, so no two sound quite alike. Both loops are made round
# their length, so their ends run into their starts.
import sys
from pathlib import Path

import numpy as np
import soundfile as sf

from engine_sound_gen import RATE, band, decay, level, place, unit

# The horn's chimes, in Hz: D sharp 4, F sharp 4, G sharp 4, B 4, D sharp 5. None is quite in tune, as none is.
CHIMES = (311.13, 369.99, 415.30, 493.88, 622.25)
DETUNE = (1.000, 1.004, 0.997, 1.003, 0.998)
# How loud each chime is against the others.
CHIME_LEVEL = (1.0, 0.95, 1.0, 0.9, 0.8)
# The held chord's loop, and the start and the end, in seconds; how long the start's end fades under the loop; and
# how long the end takes to come in over it.
HORN_LOOP, HORN_START, HORN_END, START_FADE, END_RISE = 3.0, 0.6, 1.8, 0.2, 0.08
# How hard the chord is driven into its own rounding off: loud horns are rough.
HORN_DRIVE = 3.2
# The hiss of the air through the chimes, against their notes; and the horn's echo, against the horn.
HISS, ECHO = 0.07, 0.22
# What comes back of the held chord from near by, against the chord.
NEAR = 0.3

# The bell's partials: each its frequency in Hz, how loud it's struck, and how long it rings, in seconds (the time it
# takes to fall to about a third).
PARTIALS = ((588, 0.55, 1.10), (1176, 1.00, 0.75), (1415, 0.60, 0.55), (1790, 0.45, 0.42), (2395, 0.85, 0.48),
            (3110, 0.40, 0.26), (3590, 0.30, 0.20), (4830, 0.22, 0.14), (6050, 0.12, 0.09))
# How far apart each partial's two tones are, as a share of its frequency.
WARBLE = 0.0022
# The ringer: strikes a second, and how many the loop has.
STRIKE_RATE, STRIKES = 2.5, 8
# The clapper's knock, against the bell's ring.
KNOCK = 0.5
# Where the bell's run of chances starts: no two of its strikes are alike, and which they are is this.
BELL_CHANCES = {"bit_generator": "PCG64", "state": {"state": 144022126848963667292974697831998980393, "inc": 233193750087604940414945475171846202189},
                "has_uint32": 0, "uinteger": 0}


def wander(n, random, low, high):
    """Slow unsteadiness, round a length of n samples: noise between two frequencies, its peaks at 1."""
    f = np.fft.rfftfreq(n, 1 / RATE)
    f[0] = 1e-6
    spectrum = np.fft.rfft(random.standard_normal(n)) * band(f, low, high)
    spectrum[0] = 0
    return unit(np.fft.irfft(spectrum, n))


def chime(note, pressure, pitch, random, phases):
    """One chime over a stretch of time: `pressure` is how hard the air blows it, 0 to 1, sample by sample, and `pitch`
    its note against where it belongs. Every multiple of the note up to 9 kHz, the higher ones needing more air to
    speak. `phases` is where each multiple starts in its swing, which a chime keeps from one sound to the next."""
    turns = np.cumsum(note * pitch) / RATE
    sound = np.zeros(len(pressure))
    for k in range(1, int(9000 / note) + 1):
        at = k * note
        # What the diaphragm's puffs give, falling off above 1,400 Hz and faster above 4,500; what the horn carries,
        # less below 350; and its bell, which throws best about 1,700 and again about 3,000.
        gain = 1 / (1 + (at / 1400) ** 2) ** 0.75 / (1 + (at / 4500) ** 4) * at ** 2 / (at ** 2 + 350 ** 2)
        gain *= 1 + 0.9 * np.exp(-((at - 1700) / 500) ** 2) + 0.5 * np.exp(-((at - 3000) / 600) ** 2)
        sound += gain * pressure ** (1 + 0.45 * (k - 1) ** 0.6) * np.sin(2 * np.pi * k * turns + phases[k - 1])
    return sound


def chime_phases(random):
    """Where each multiple of each chime's note starts: all but together, as a diaphragm's puffs have them."""
    return [random.uniform(-0.35, 0.35, 40) for _ in CHIMES]


def hiss(n, random, pressure):
    """The air through the chimes: noise from 1,200 to 7,000 Hz, as loud as the air blows."""
    f = np.fft.rfftfreq(n, 1 / RATE)
    f[0] = 1e-6
    return unit(np.fft.irfft(np.fft.rfft(random.standard_normal(n)) * band(f, 1200, 7000), n)) * pressure


def horn_loop(random, phases):
    n = int(round(HORN_LOOP * RATE))
    sound = np.zeros(n)
    notes = []
    for i, note in enumerate(CHIMES):
        # A whole number of swings in the loop, so its end meets its start.
        tuned = round(note * DETUNE[i] * HORN_LOOP) / HORN_LOOP
        notes.append(tuned)
        unsteady = 1 + 0.003 * wander(n, random, 1.5, 9)
        flutter = 1 + 0.08 * wander(n, random, 3, 14)
        sound += CHIME_LEVEL[i] * flutter * chime(tuned, np.ones(n), unsteady, random, phases[i])
    return sound + HISS * np.abs(sound).max() * hiss(n, random, np.ones(n)), notes


def horn_start(random, phases, notes):
    n = int(HORN_START * RATE)
    t = np.arange(n) / RATE
    sound, blown = np.zeros(n), np.zeros(n)
    # The valve opens and the air reaches the chimes one after another, the long ones last.
    for i, (note, late) in enumerate(zip(notes, (0.11, 0.075, 0.05, 0.025, 0.0))):
        since = np.maximum(t - late, 0)
        pressure = 1 - np.exp(-since / 0.055)
        # Each starts flat and climbs to its note as the air comes up.
        pitch = 1 - 0.07 * np.exp(-since / 0.06)
        sound += CHIME_LEVEL[i] * chime(note, pressure, pitch, random, phases[i])
        blown += pressure / len(notes)
    # The rush of air before the chimes speak, and its hiss after.
    rush = hiss(n, random, np.exp(-t / 0.05) * np.clip(t / 0.004, 0, 1))
    return sound, HISS * hiss(n, random, blown) + 0.35 * rush


def horn_end(random, phases, notes):
    # Half a second of the held chord first, which isn't kept: only its echo is, coming back after the horn's let go.
    lead = int(0.5 * RATE)
    n = int(HORN_END * RATE) + lead
    t = (np.arange(n) - lead) / RATE
    sound, blown = np.zeros(n), np.zeros(n)
    # The valve shuts and the chimes run out of air, the short ones first.
    for i, (note, late) in enumerate(zip(notes, (0.11, 0.095, 0.085, 0.07, 0.06))):
        pressure = np.exp(-np.maximum(t - late, 0) / 0.065)
        # Each sags as it goes.
        pitch = 1 - 0.04 * (1 - np.sqrt(pressure))
        sound += CHIME_LEVEL[i] * chime(note, pressure, pitch, random, phases[i])
        blown += pressure / len(notes)
    return sound, HISS * hiss(n, random, blown), lead


def echo(sound, random):
    """What comes back of a sound from the country round about: itself, late, smeared out over a second and dulled."""
    n = len(sound)
    t = np.arange(n) / RATE
    f = np.fft.rfftfreq(n, 1 / RATE)
    f[0] = 1e-6
    back = random.standard_normal(n) * np.exp(-np.maximum(t - 0.09, 0) / 0.42) * (t >= 0.09)
    back = np.fft.irfft(np.fft.rfft(back) * band(f, 150, 2600), n)
    return np.fft.irfft(np.fft.rfft(sound) * np.fft.rfft(back / np.sqrt(np.sum(back ** 2))), n)


def near(sound, random, round_loop):
    """What comes back of a sound from near by: a few copies of it, a few hundredths of a second late, each fainter
    and duller than the last. Round the sound's own length for a loop."""
    n = len(sound)
    f = np.fft.rfftfreq(n, 1 / RATE)
    f[0] = 1e-6
    back = np.zeros(n)
    for late, loud in ((0.017, 0.5), (0.031, -0.4), (0.048, 0.33), (0.071, -0.27), (0.103, 0.2), (0.148, 0.14)):
        place(back, (late + random.uniform(-0.002, 0.002)) * RATE, loud)
    came = np.fft.irfft(np.fft.rfft(sound) * np.fft.rfft(back) * band(f, 200, 3500), n)
    if not round_loop:
        # (What would have come round from the sound's end isn't there at its start.)
        came[:int(0.15 * RATE)] *= np.linspace(0, 1, int(0.15 * RATE)) ** 2
    return came


def rounded(sound, full):
    """A horn sound brought to the loop's own loudness (`full` is the held chord's highest peak) and rounded off as
    the loop is, so the three run into each other."""
    return 0.86 * np.tanh(HORN_DRIVE * sound / full) / np.tanh(HORN_DRIVE)


def horn(random):
    phases = chime_phases(random)
    held, notes = horn_loop(random, phases)
    held = held + NEAR * near(held, random, True)
    full = np.abs(held).max()
    # The loop's ends meet where it's quietest.
    loop = rounded(held, full)
    quiet = np.abs(loop) + np.abs(np.roll(loop, -1) - loop) + np.abs(loop - np.roll(loop, 1))
    loop = np.roll(loop, -int(np.argmin(quiet)))

    chord, air = horn_start(random, phases, notes)
    start = chord + air * full
    start = rounded(start + NEAR * near(start, random, False), full)
    fade = int(START_FADE * RATE)
    start[len(start) - fade:] *= 0.5 + 0.5 * np.cos(np.pi * np.arange(fade) / fade)
    start[:int(0.002 * RATE)] *= np.linspace(0, 1, int(0.002 * RATE))

    chord, air, lead = horn_end(random, phases, notes)
    dry = chord + air * full
    dry = rounded(dry + NEAR * near(dry, random, False), full)
    end = (dry + ECHO * echo(dry, random))[lead:]
    end *= min(1, 0.98 / np.abs(end).max())
    rise = int(END_RISE * RATE)
    end[:rise] *= 0.5 - 0.5 * np.cos(np.pi * np.arange(rise) / rise)
    fade = int(0.3 * RATE)
    end[len(end) - fade:] *= 0.5 + 0.5 * np.cos(np.pi * np.arange(fade) / fade)
    return start, loop, end


def bell(random):
    period = RATE / STRIKE_RATE
    n = int(round(period * STRIKES))
    f = np.fft.rfftfreq(n, 1 / RATE)
    f[0] = 1e-6
    # The ringer's strikes: never quite on time, nor quite as hard.
    struck = np.zeros(n)
    for k in range(STRIKES):
        at = k * period + (random.normal(0, 0.004 * RATE) if k else 0)
        whole = int(np.floor(at))
        part = at - whole
        strength = 1 + 0.12 * random.standard_normal()
        struck[whole % n] += strength * (1 - part)
        struck[(whole + 1) % n] += strength * part
    strikes = np.fft.rfft(struck)
    # Each partial rings on from every strike, round the loop as often as it takes to die away.
    long = np.arange(8 * n) / RATE
    sound = np.zeros(n)
    for tone, loud, rings in PARTIALS:
        ring = np.zeros(8 * n)
        for side, share in ((-1, 0.6), (1, 0.4)):
            ring += share * np.exp(-long / rings) * np.sin(2 * np.pi * tone * (1 + side * WARBLE / 2) * long + random.uniform(0, 0.3))
        # (The clapper stays on the bell a thousandth of a second: the highest partials are struck less sharply.)
        ring *= 1 - np.exp(-long / 0.0006)
        sound += loud * np.fft.irfft(strikes * np.fft.rfft(ring.reshape(8, n).sum(axis=0)), n)
    # The clapper's knock: a click of noise, and the thud of it.
    click = np.fft.irfft(np.fft.rfft(random.standard_normal(n) * np.fft.irfft(strikes * decay(n, 0.004), n)) * band(f, 1800, 9000), n)
    thud = np.fft.irfft(strikes * np.fft.rfft(np.exp(-np.arange(n) / (0.02 * RATE)) * np.sin(2 * np.pi * 240 * np.arange(n) / RATE)), n)
    sound = unit(sound) + KNOCK * (unit(click) + 0.2 * unit(thud))
    sound = 0.92 * np.tanh(1.2 * sound / np.abs(sound).max()) / np.tanh(1.2)
    # The loop starts a moment before its first strike.
    return np.roll(sound, int(0.003 * RATE))


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent / "src/main/resources/assets/arcforge_railroading/sounds/stock"
    out.mkdir(parents=True, exist_ok=True)
    random = np.random.default_rng(5)
    start, loop, end = horn(random)
    # The bell has its own chances, the ones it has always been made from, whatever the horn takes of its.
    random = np.random.Generator(np.random.PCG64())
    random.bit_generator.state = BELL_CHANCES
    for name, sound in (("horn_start", start), ("horn", loop), ("horn_end", end), ("bell", bell(random))):
        sf.write(out / f"{name}.ogg", sound.astype(np.float32), RATE, format="OGG", subtype="VORBIS")
        print(f"{name}.ogg: {len(sound) / RATE:.3f} s, peak {np.abs(sound).max():.2f}, level {level(sound):.3f}")


if __name__ == "__main__":
    main()
