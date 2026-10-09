"""
Makes the snow that skis throw up, a few pixels of it at a time, and the tracks that they and a board leave in
it, and writes them where the game looks for them.

    python tools/make_particles.py

Needs numpy and Pillow. The pictures come out the same each time. Any of them can be replaced by one drawn by
hand under the same name: the game takes whatever is in that folder for something a particle may be drawn with,
and SkiSnow and SkiTracks ask for these by name.
"""

import pathlib

import numpy as np
from PIL import Image

OUT = pathlib.Path(__file__).resolve().parent.parent / "common/src/main/resources/assets/ski/textures/particle"

# Snow in the light, and in its own shade.
LIT = (255, 255, 255)
SHADE = (226, 238, 252)
# And where it has been pressed down: darker than any snow is, and laid over it thinly, so that it is a shade
# on snow in the light and on snow in a corner alike.
PRESSED = (118, 140, 184)


def grains(rng, size=8):
	"""A clump of snow as it comes off an edge: a few pixels that hang together, and one or two that have come away."""
	have = np.zeros((size, size), bool)
	have[size // 2 - rng.integers(0, 2), size // 2 - rng.integers(0, 2)] = True
	for _ in range(rng.integers(2, 6)):
		ys, xs = np.nonzero(have)
		at = rng.integers(0, ys.size)
		dy, dx = ((0, 1), (1, 0), (0, -1), (-1, 0))[rng.integers(0, 4)]
		have[np.clip(ys[at] + dy, 1, size - 2), np.clip(xs[at] + dx, 1, size - 2)] = True
	for _ in range(rng.integers(1, 3)):
		angle, far = rng.random() * 2 * np.pi, 2.2 + rng.random() * 1.2
		have[int(np.clip(round(size / 2 - 0.5 + np.sin(angle) * far), 0, size - 1)), int(np.clip(round(size / 2 - 0.5 + np.cos(angle) * far), 0, size - 1))] = True
	picture = np.zeros((size, size, 4), np.uint8)
	# Lit from above: what has snow over it is in the shade of that.
	under = np.roll(have, 1, axis=0) & have
	picture[have] = (*LIT, 255)
	picture[under] = (*SHADE, 255)
	return picture


def dust(rng, size=32):
	"""A puff of the finest of it, which hangs in the air: thick in the middle and thinning out to nothing, in lumps."""
	y, x = np.mgrid[0:size, 0:size] + 0.5
	thick = np.zeros((size, size))
	for _ in range(9):
		# As far out as the picture goes, and no further: what of it is empty is so much of a particle that is not seen.
		angle, far, wide = rng.random() * 2 * np.pi, (0.3 + 0.7 * rng.random()) * size * 0.17, size * (0.33 + rng.random() * 0.06)
		cx, cy = size / 2 + np.cos(angle) * far, size / 2 + np.sin(angle) * far
		thick = np.maximum(thick, 1 - ((x - cx) ** 2 + (y - cy) ** 2) / wide ** 2)
	thick = np.clip(thick, 0, 1) ** 1.1 * (0.6 + 0.5 * rng.random((size, size)))
	# In a few steps and not a smooth fading, as everything else in the game is drawn.
	steps = np.array([0, 70, 120, 175, 225])
	alpha = steps[np.clip(np.floor(thick * 5.2), 0, 4).astype(int)]
	picture = np.zeros((size, size, 4), np.uint8)
	picture[..., :3] = np.where((thick > 0.55)[..., None], LIT, SHADE)
	picture[..., 3] = alpha
	picture[alpha == 0] = 0
	return picture


def track(rng, size=8):
	"""
	What skis leave that run straight: two grooves side by side, the way they went from the top of the picture
	to the bottom of it. Each is deeper along the one side, which the light does not get into.
	"""
	picture = np.zeros((size, size, 4), np.uint8)
	for groove in (1, 5):
		for row in range(size):
			picture[row, groove] = (*PRESSED, 100 if rng.random() < 0.15 else 125)
			picture[row, groove + 1] = (*PRESSED, 0 if rng.random() < 0.1 else 75)
	return picture


def board(rng, size=8):
	"""
	What a board leaves that runs straight: all that it is wide pressed flat and no deeper than that, and a
	line at either side where its edges were.
	"""
	picture = np.zeros((size, size, 4), np.uint8)
	for row in range(size):
		for column in range(size):
			edge = column in (0, size - 1)
			picture[row, column] = (*PRESSED, (110 if rng.random() < 0.85 else 85) if edge else (55 if rng.random() < 0.8 else 75))
	return picture


def edge(rng, wide=4, size=8):
	"""
	What a board leaves that is leant over on its edge: the one line that the edge cut, deep in the middle of
	it and less so at either side, where the snow gave.
	"""
	picture = np.zeros((size, wide, 4), np.uint8)
	for row in range(size):
		for column in range(wide):
			side = column in (0, wide - 1)
			picture[row, column] = (*PRESSED, (70 if rng.random() < 0.8 else 45) if side else (150 if rng.random() < 0.85 else 125))
	return picture


def scrape(rng, wide=16, size=8):
	"""
	What skis leave that are slid on sideways, or run in deep snow: all of the width of them scraped, in
	streaks the way they went, and ragged at either side.
	"""
	picture = np.zeros((size, wide, 4), np.uint8)
	steps = (55, 75, 95, 115)
	for column in range(wide):
		edge = min(column, wide - 1 - column)
		# Thin at the sides, and of a thickness of its own in each streak between them.
		streak = 0 if edge == 0 else 1 if edge == 1 else rng.integers(1, 4)
		for row in range(size):
			step = int(np.clip(streak + (rng.random() < 0.2) - (rng.random() < 0.2), 0, 3))
			if edge > 0 or rng.random() < 0.5:
				picture[row, column] = (*PRESSED, steps[step])
	return picture


def main():
	OUT.mkdir(parents=True, exist_ok=True)
	rng = np.random.default_rng(1936)
	for name, make, count in (("snow", grains, 4), ("snow_dust", dust, 4)):
		for i in range(count):
			Image.fromarray(make(rng), "RGBA").save(OUT / f"{name}_{i}.png", optimize=True)
			print(f"{name}_{i}.png")
	# After the others, which are as they were whatever is made here.
	for name, make in (("snow_track", track), ("snow_scrape", scrape), ("snow_board", board), ("snow_edge", edge)):
		Image.fromarray(make(rng), "RGBA").save(OUT / f"{name}.png", optimize=True)
		print(f"{name}.png")


if __name__ == "__main__":
	main()
