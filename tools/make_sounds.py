"""
Makes the mod's sounds, which are all noise of one shape or another, and writes them where the game looks for them.

    python tools/make_sounds.py

Needs numpy, and ffmpeg on the path to pack them as Ogg Vorbis. The sounds come out the same each time. Any of
them can be replaced by a recording under the same name: mono, or the game does not place it, and for those in
glide/, edge/ and skid/ one that can be played end to end without a seam.
"""

import pathlib
import subprocess
import tempfile
import wave

import numpy as np

RATE = 44100
OUT = pathlib.Path(__file__).resolve().parent.parent / "common/src/main/resources/assets/ski/sounds"


def noise(rng, seconds, shape):
	"""Noise with a spectrum of the given shape, of unit power. It repeats without a seam, being made of whole cycles."""
	n = round(seconds * RATE)
	freq = np.fft.rfftfreq(n, 1 / RATE)
	spectrum = shape(np.maximum(freq, 1e-3)) * np.exp(2j * np.pi * rng.random(freq.size))
	spectrum[0] = 0
	out = np.fft.irfft(spectrum, n)
	return out / np.sqrt(np.mean(out * out))


def band(low, high, rise=2.0, fall=2.0):
	"""Lets through what lies between two frequencies, rolling off on either side as steeply as asked."""
	return lambda f: 1 / np.sqrt((1 + (low / f) ** (2 * rise)) * (1 + (f / high) ** (2 * fall)))


def level(sound, power):
	"""Brought to a loudness: that of the game's own sounds, which are quiet ones."""
	return sound * power / np.sqrt(np.mean(sound * sound))


def strike(n, attack, decay, delay=0.0):
	"""The loudness of something struck: up in no time and dying away."""
	t = np.arange(n) / RATE - delay
	return np.where(t < 0, 0, (1 - np.exp(-np.maximum(t, 0) / attack)) * np.exp(-np.maximum(t, 0) / decay))


def thump(n, start, end, decay):
	"""A dull blow, falling in pitch as it dies."""
	t = np.arange(n) / RATE
	pitch = end + (start - end) * np.exp(-t / (decay * 0.6))
	return np.sin(2 * np.pi * np.cumsum(pitch) / RATE) * np.exp(-t / decay)


def shot(sound, peak_at=0.5):
	"""A sound that is played once: brought to a loudness by its peak, and ended at nothing."""
	n = sound.size
	fade = round(0.01 * RATE)
	sound = sound.copy()
	sound[n - fade:] *= np.linspace(1, 0, fade)
	return sound * peak_at / np.max(np.abs(sound))


# What skis sound like running straight, and what the edges add when they are made to cut. Four seconds of each.
#
# Each is one steady hush and nothing else, told from the others by where it lies: all that changes while it is
# heard is what the game does to it with the skier's speed. Three things were tried and are left out for what
# they did. Much above a few kHz is shrill next to the game's own sounds, which have next to nothing there.
# A loudness that wanders within the sound, meant for the grain of snow or for blades of grass, crackles. And
# anything low rumbles, noise in a narrow band being unsteady by itself: under grass it was thunder.

def glide_snow(rng, s=4.0):
	"""A soft hush."""
	return level(noise(rng, s, band(900, 3000, 2, 4)), 0.055)


def edge_snow(rng, s=4.0):
	"""The same, fuller and brighter."""
	return level(noise(rng, s, band(1000, 4000, 2, 4)), 0.07)


def glide_ice(rng, s=4.0):
	"""Thin and clean: there is nothing loose on ice to run through."""
	return level(noise(rng, s, band(1800, 4500, 2, 4)), 0.03)


def edge_ice(rng, s=4.0):
	"""Steel drawn across ice: the same, with more to it. No ring, which would make it unsteady."""
	return level(noise(rng, s, band(1400, 4200, 2, 4)), 0.05)


def glide_grass(rng, s=4.0):
	"""Blades brushed aside: more breath than body, as grass is to walk through."""
	return level(noise(rng, s, band(1800, 5000, 2, 3)), 0.03)


def edge_grass(rng, s=4.0):
	"""Dragged through it."""
	return level(noise(rng, s, band(1300, 4500, 2, 3)), 0.04)


# What skis add that have let go and slide sideways: the same kind of hush again, lower than the others and
# wider, which is the whole length of the skis scraping where the edges only cut.

def skid_snow(rng, s=4.0):
	"""Snow shoved along: coarser than the edges, and under them."""
	return level(noise(rng, s, band(700, 2600, 2, 3)), 0.075)


def skid_ice(rng, s=4.0):
	"""Steel dragged flat across ice."""
	return level(noise(rng, s, band(1100, 3600, 2, 4)), 0.055)


def skid_grass(rng, s=4.0):
	"""Torn through."""
	return level(noise(rng, s, band(900, 3200, 2, 3)), 0.045)


# The edges letting go: a rush of that, up at once and gone in a breath. Each a little different from the last.

def loose_snow(rng, s=0.45):
	n = round(s * RATE)
	return shot(noise(rng, s, band(700 * rng.uniform(0.9, 1.1), 2800, 2, 3)) * strike(n, 0.02, 0.11), 0.45)


def loose_ice(rng, s=0.35):
	n = round(s * RATE)
	return shot(noise(rng, s, band(1100 * rng.uniform(0.9, 1.1), 3800, 2, 4)) * strike(n, 0.01, 0.08), 0.4)


def loose_grass(rng, s=0.4):
	n = round(s * RATE)
	return shot(noise(rng, s, band(900 * rng.uniform(0.9, 1.1), 3200, 2, 3)) * strike(n, 0.02, 0.09), 0.4)


# A pole put in the ground. Each a little different from the last, by the numbers drawn for it.

def pole_snow(rng, s=0.25):
	"""A dull crunch."""
	n = round(s * RATE)
	crunch = noise(rng, s, band(400, 2500, 1, 2.5)) * strike(n, 0.003, 0.04)
	return shot(crunch + 0.4 * thump(n, 160 * rng.uniform(0.9, 1.1), 90, 0.03))


def pole_ice(rng, s=0.15):
	"""The tock of a steel tip, soft, with no more of a ring than ice has."""
	n = round(s * RATE)
	t = np.arange(n) / RATE
	tick = noise(rng, s, band(900, 3000, 2, 3)) * strike(n, 0.002, 0.012)
	ring = sum(loud * np.sin(2 * np.pi * pitch * rng.uniform(0.94, 1.06) * t) * np.exp(-t / decay)
			for pitch, decay, loud in ((1700, 0.012, 0.3), (2600, 0.008, 0.12)))
	return shot(tick + ring * strike(n, 0.002, 1) + 0.4 * thump(n, 200, 120, 0.012))


def pole_grass(rng, s=0.25):
	"""A soft blow through the grass and into the earth."""
	n = round(s * RATE)
	rustle = noise(rng, s, band(800, 3000, 1.5, 3)) * strike(n, 0.005, 0.045)
	return shot(rustle + 0.5 * thump(n, 180 * rng.uniform(0.9, 1.1), 100, 0.03))


# Something going by close, a tree or a rock: a rush that swells and is gone, higher as it comes by than before
# or after, the way air is heard between the two. Each a little different from the last.

def pass_by(rng, s=0.5):
	n = round(s * RATE)
	t = np.arange(n) / RATE
	by = s * rng.uniform(0.32, 0.4)
	near = np.exp(-((t - by) / (s * 0.16)) ** 2)
	low = noise(rng, s, band(300 * rng.uniform(0.9, 1.1), 1200, 1.5, 2.5))
	high = noise(rng, s, band(900 * rng.uniform(0.9, 1.1), 3000, 2, 3))
	swell = np.where(t < by, near, np.exp(-((t - by) / (s * 0.26)) ** 2))
	return shot((low * (1 - near) + high * near) * swell * strike(n, 0.03, 10), 0.45)


SOUNDS = {
	"glide/snow": glide_snow, "edge/snow": edge_snow,
	"glide/ice": glide_ice, "edge/ice": edge_ice,
	"glide/grass": glide_grass, "edge/grass": edge_grass,
	"pole/snow1": pole_snow, "pole/snow2": pole_snow, "pole/snow3": pole_snow,
	"pole/ice1": pole_ice, "pole/ice2": pole_ice, "pole/ice3": pole_ice,
	"pole/grass1": pole_grass, "pole/grass2": pole_grass, "pole/grass3": pole_grass,
	# What is added goes on the end: each is made from a number that is its place here.
	"skid/snow": skid_snow, "skid/ice": skid_ice, "skid/grass": skid_grass,
	"loose/snow1": loose_snow, "loose/snow2": loose_snow,
	"loose/ice1": loose_ice, "loose/ice2": loose_ice,
	"loose/grass1": loose_grass, "loose/grass2": loose_grass,
	"pass/1": pass_by, "pass/2": pass_by, "pass/3": pass_by,
}


def main():
	with tempfile.TemporaryDirectory() as scratch:
		for seed, (name, make) in enumerate(SOUNDS.items()):
			sound = make(np.random.default_rng(1000 + seed))
			raw = pathlib.Path(scratch) / "sound.wav"
			with wave.open(str(raw), "wb") as file:
				file.setnchannels(1)
				file.setsampwidth(2)
				file.setframerate(RATE)
				file.writeframes((sound.clip(-1, 1) * 32767).astype("<i2").tobytes())
			packed = OUT / (name + ".ogg")
			packed.parent.mkdir(parents=True, exist_ok=True)
			# Nothing in the file but the sound, or it would differ each time it is made.
			subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", str(raw), "-c:a", "libvorbis", "-q:a", "5", "-ac", "1",
					"-map_metadata", "-1", "-fflags", "+bitexact", "-flags:a", "+bitexact", str(packed)], check=True)
			print(f"{name}: {sound.size / RATE:.2f} s, peak {np.max(np.abs(sound)):.2f}, power {np.sqrt(np.mean(sound * sound)):.3f}")


if __name__ == "__main__":
	main()
