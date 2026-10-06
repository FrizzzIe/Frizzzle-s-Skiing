"""
Makes the mod's sounds, which are all noise of one shape or another, and writes them where the game looks for them.

    python tools/make_sounds.py

Needs numpy, and ffmpeg on the path to pack them as Ogg Vorbis. The sounds come out the same each time. Any of
them can be replaced by a recording under the same name: mono, or the game does not place it, and for those in
glide/ and edge/ one that can be played end to end without a seam.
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


def peak(at, sharp):
	"""A resonance."""
	return lambda f: 1 / np.sqrt(1 + (sharp * (f / at - at / f)) ** 2)


def grain(rng, seconds, low, high, depth):
	"""A loudness that wanders, at the rates between the two given: what makes a hiss granular or a scrape chatter."""
	return np.exp(depth * noise(rng, seconds, band(low, high)))


def bursts(rng, seconds, rate, attack, decay):
	"""A loudness made of many small swishes, so many a second, come and gone in the times given: blades of grass."""
	n = round(seconds * RATE)
	hits = np.zeros(n)
	at = rng.integers(0, n, round(seconds * rate))
	np.add.at(hits, at, rng.exponential(1, at.size))
	t = np.arange(n) / RATE
	swish = (1 - np.exp(-t / attack)) * np.exp(-t / decay)
	# Around the end and in again at the beginning, to stay seamless.
	out = np.fft.irfft(np.fft.rfft(hits) * np.fft.rfft(swish), n)
	return out / np.mean(out)


def level(sound, power):
	"""Brought to a loudness: that of the game's own sounds, which are quiet ones."""
	return sound * power / np.sqrt(np.mean(sound * sound))


def swell(rng, seconds, depth):
	"""A loudness that comes and goes slowly, as it does over ground that is never quite even."""
	return (1 + depth * noise(rng, seconds, band(0.5, 4))).clip(0.4)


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
# All of it is kept dull and even. The game's own sounds have next to nothing above a few kHz, and next to them
# anything brighter is shrill; and a loudness that jumps about within a sound crackles, where it was meant to
# be the grain of snow.

def glide_snow(rng, s=4.0):
	"""A soft hush."""
	hush = noise(rng, s, band(700, 2600, 1, 2.5)) + 0.4 * noise(rng, s, band(200, 800))
	return level(hush * swell(rng, s, 0.15), 0.06)


def edge_snow(rng, s=4.0):
	"""Fuller and a little coarser, with snow ground up under it."""
	hush = noise(rng, s, band(600, 3400, 1, 2.5)) + 0.6 * noise(rng, s, band(120, 600))
	return level(hush * grain(rng, s, 6, 25, 0.22) * swell(rng, s, 0.15), 0.075)


def glide_ice(rng, s=4.0):
	"""Thinner than snow, over the hollow rumble of the ice."""
	hiss = noise(rng, s, band(1400, 3600, 2, 3)) + 0.7 * noise(rng, s, band(60, 220))
	return level(hiss * swell(rng, s, 0.1), 0.045)


def edge_ice(rng, s=4.0):
	"""Steel dragged across ice, with the least of a ring to it and a slow chatter."""
	scrape = lambda f: band(1000, 3200, 2, 3)(f) * (1 + 0.8 * peak(2000, 2)(f))
	return level(noise(rng, s, scrape) * grain(rng, s, 8, 35, 0.28) * swell(rng, s, 0.15), 0.06)


def glide_grass(rng, s=4.0):
	"""Blades brushed aside, so many at once that they run together."""
	blades = noise(rng, s, band(400, 2000, 1, 2.5)) * (0.5 + bursts(rng, s, 250, 0.008, 0.035))
	return level(blades + 0.3 * noise(rng, s, band(150, 600)), 0.06)


def edge_grass(rng, s=4.0):
	"""Dragged through it, down to the earth."""
	tearing = 0.5 + bursts(rng, s, 150, 0.01, 0.05)
	blades = noise(rng, s, band(250, 1500, 1, 2.5)) * tearing
	return level(blades + 0.6 * noise(rng, s, band(70, 250)) * tearing, 0.075)


# A pole put in the ground. Each a little different from the last, by the numbers drawn for it.

def pole_snow(rng, s=0.25):
	"""A dull crunch."""
	n = round(s * RATE)
	crunch = noise(rng, s, band(300, 2000, 1, 2.5)) * strike(n, 0.003, 0.04) * grain(rng, s, 30, 120, 0.3)
	return shot(crunch + 0.6 * thump(n, 160 * rng.uniform(0.9, 1.1), 90, 0.03))


def pole_ice(rng, s=0.15):
	"""The tock of a steel tip, with no more of a ring than ice has."""
	n = round(s * RATE)
	t = np.arange(n) / RATE
	tick = noise(rng, s, band(1000, 3500, 2, 3)) * strike(n, 0.0005, 0.006)
	ring = sum(loud * np.sin(2 * np.pi * pitch * rng.uniform(0.94, 1.06) * t) * np.exp(-t / decay)
			for pitch, decay, loud in ((1700, 0.012, 0.5), (2600, 0.008, 0.25)))
	return shot(tick + ring * strike(n, 0.0005, 1) + 0.4 * thump(n, 200, 120, 0.012))


def pole_grass(rng, s=0.25):
	"""A soft blow into the earth, through the grass."""
	n = round(s * RATE)
	rustle = 0.7 * noise(rng, s, band(250, 1500, 1, 2.5)) * strike(n, 0.005, 0.045)
	return shot(thump(n, 150 * rng.uniform(0.9, 1.1), 80, 0.04) + rustle)


SOUNDS = {
	"glide/snow": glide_snow, "edge/snow": edge_snow,
	"glide/ice": glide_ice, "edge/ice": edge_ice,
	"glide/grass": glide_grass, "edge/grass": edge_grass,
	"pole/snow1": pole_snow, "pole/snow2": pole_snow, "pole/snow3": pole_snow,
	"pole/ice1": pole_ice, "pole/ice2": pole_ice, "pole/ice3": pole_ice,
	"pole/grass1": pole_grass, "pole/grass2": pole_grass, "pole/grass3": pole_grass,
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
