"""
Makes the pictures of the snowboard: the one that is laid over the board under a rider's feet, and the one that
stands for it in a hand or a chest, and writes them where the game looks for them.

    python tools/make_snowboard.py

Needs Pillow. The pictures come out the same each time. The deck wears the glacier paint of deck_paint.py, in an
atlas the size the workshop paints at. Either picture can be replaced by one drawn by hand under the same name:
continuous deck and base strips for DeckMesh, plus binding material swatches at row 44, laid out in 64 units.
"""

import pathlib

from PIL import Image
from make_bindings import swatches

import deck_paint

OUT = pathlib.Path(__file__).resolve().parent.parent / "src/main/resources/assets/ski/textures"

# What the boots are strapped into.
STRAP = (24, 24, 28, 255)
STRAP_LIT = (62, 64, 72, 255)


def fill(picture, x, y, w, h, colour):
	for at in range(x, x + w):
		for down in range(y, y + h):
			picture.putpixel((at, down), colour)


def box(picture, u, v, w, h, d, top, bottom, side):
	"""A box as the game unfolds one: its top and bottom side by side, and under them its four sides in a row."""
	fill(picture, u + d, v, w, d, top)
	fill(picture, u + d + w, v, w, d, bottom)
	fill(picture, u, v + d, 2 * (d + w), h, side)


def entity():
	picture = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
	# Retain the old cube region for resource compatibility; new bindings use the material swatches.
	box(picture, 0, 36, 8, 1, 3, STRAP, STRAP, STRAP)
	fill(picture, 3, 37, 8, 1, STRAP_LIT)
	# One uninterrupted graphic covers the entire curved deck, including both tips, with opaque padding around each
	# strip for UV endpoints and texture filtering.
	return deck_paint.paint_board(deck_paint.upscale(swatches(picture)))


if __name__ == "__main__":
	entity().save(OUT / "entity/snowboard.png")
	deck_paint.icon(True).save(OUT / "item/snowboard.png")
