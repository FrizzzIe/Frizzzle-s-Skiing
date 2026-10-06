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


def level(sound, power, ceiling=0.8):
	"""Brought to a loudness, with the peaks that would not fit rounded off, and room left for what packing adds to them."""
	sound = sound * power / np.sqrt(np.mean(sound * sound))
	return ceiling * np.tanh(sound / ceiling)


def strike(n, attack, decay, delay=0.0):
	"""The loudness of something struck: up in no time and dying away."""
	t = np.arange(n) / RATE - delay
	return np.where(t < 0, 0, (1 - np.exp(-np.maximum(t, 0) / attack)) * np.exp(-np.maximum(t, 0) / decay))


def thump(n, start, end, decay):
	"""A dull blow, falling in pitch as it dies."""
	t = np.arange(n) / RATE
	pitch = end + (start - end) * np.exp(-t / (decay * 0.6))
	return np.sin(2 * np.pi * np.cumsum(pitch) / RATE) * np.exp(-t / decay)


def shot(sound, peak_at=0.85):
	"""A sound that is played once: as loud as it will go, and ended at nothing."""
	n = sound.size
	fade = round(0.01 * RATE)
	sound = sound.copy()
	sound[n - fade:] *= np.linspace(1, 0, fade)
	return sound * peak_at / np.max(np.abs(sound))


# What skis sound like running straight, and what the edges add when they are made to cut. Four seconds of each.

def glide_snow(rng, s=4.0):
	"""A soft hiss, a little grainy."""
	hiss = noise(rng, s, band(1800, 7000, 1.5, 2.5)) + 0.35 * noise(rng, s, band(600, 2500))
	return level(hiss * grain(rng, s, 20, 120, 0.35) * (1 + 0.2 * noise(rng, s, band(1.5, 9))).clip(0.3), 0.15)


def edge_snow(rng, s=4.0):
	"""Brighter and coarser, with snow ground up under it."""
	hiss = noise(rng, s, band(1500, 9000, 1, 2.5)) + 0.6 * noise(rng, s, band(200, 1200))
	return level(hiss * grain(rng, s, 15, 90, 0.8) * (1 + 0.2 * noise(rng, s, band(1, 6))).clip(0.3), 0.19)


def glide_ice(rng, s=4.0):
	"""Thin and high, over the hollow rumble of the ice."""
	hiss = noise(rng, s, band(3500, 10000, 2, 3)) + 0.25 * noise(rng, s, peak(950, 6)) + 0.3 * noise(rng, s, band(60, 220))
	return level(hiss * grain(rng, s, 8, 60, 0.25), 0.12)


def edge_ice(rng, s=4.0):
	"""Steel dragged across ice: it rings, and it chatters."""
	ring = lambda f: peak(2900, 5)(f) + 0.8 * peak(4700, 6)(f) + 0.6 * peak(7300, 5)(f) + 0.25 * band(2000, 12000)(f)
	return level(noise(rng, s, ring) * grain(rng, s, 40, 220, 1.1) * (1 + 0.2 * noise(rng, s, band(1, 6))).clip(0.3), 0.19)


def glide_grass(rng, s=4.0):
	"""Blades brushed aside, each a small swish."""
	blades = noise(rng, s, band(700, 4500, 1.5, 2)) * (0.25 + bursts(rng, s, 60, 0.002, 0.018))
	return level(blades + 0.15 * noise(rng, s, band(300, 1200)), 0.15)


def edge_grass(rng, s=4.0):
	"""Dragged through it and tearing at it, down to the earth."""
	tearing = bursts(rng, s, 35, 0.004, 0.04)
	blades = noise(rng, s, band(350, 3500, 1.5, 1.5)) * (0.2 + tearing)
	return level(blades + 0.5 * noise(rng, s, band(80, 300)) * (0.3 + tearing), 0.19)


# A pole put in the ground. Each a little different from the last, by the numbers drawn for it.

def pole_snow(rng, s=0.22):
	"""A crunch."""
	n = round(s * RATE)
	crunch = noise(rng, s, band(1200, 7000)) * strike(n, 0.001, 0.035) * grain(rng, s, 60, 400, 0.9)
	packed = 0.5 * noise(rng, s, band(500, 2500)) * strike(n, 0.004, 0.06, 0.008)
	return shot(crunch + packed + 0.6 * thump(n, 140 * rng.uniform(0.9, 1.1), 80, 0.025))


def pole_ice(rng, s=0.18):
	"""The tick of a steel tip, which rings, and the chips that it knocks loose."""
	n = round(s * RATE)
	t = np.arange(n) / RATE
	tick = noise(rng, s, band(3000, 14000)) * np.exp(-t / 0.0015)
	ring = sum(loud * np.sin(2 * np.pi * pitch * rng.uniform(0.94, 1.06) * t + rng.uniform(0, 6.28)) * np.exp(-t / decay)
			for pitch, decay, loud in ((3400, 0.018, 1.0), (5650, 0.012, 0.6), (8200, 0.008, 0.4)))
	chips = 0.3 * noise(rng, s, band(4000, 10000)) * strike(n, 0.002, 0.02, 0.004) * grain(rng, s, 80, 500, 0.9)
	return shot(2 * tick + ring * strike(n, 0.0003, 1) + chips)


def pole_grass(rng, s=0.25):
	"""A soft blow into the earth, through the grass."""
	n = round(s * RATE)
	rustle = 0.6 * noise(rng, s, band(500, 3500)) * strike(n, 0.004, 0.05) * grain(rng, s, 40, 300, 0.8)
	return shot(thump(n, 120 * rng.uniform(0.9, 1.1), 60, 0.04) + rustle)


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
