"""
Makes the pictures of the snowboard: the one that is laid over the board under a rider's feet, and the one that
stands for it in a hand or a chest, and writes them where the game looks for them.

    python tools/make_snowboard.py

Needs Pillow. The pictures come out the same each time. Either can be replaced by one drawn by hand under the
same name: continuous deck and base strips for DeckMesh, plus binding material swatches at row 44.
"""

import pathlib

from PIL import Image
from make_bindings import swatches

OUT = pathlib.Path(__file__).resolve().parent.parent / "common/src/main/resources/assets/ski/textures"

# The top of the board and the stripe across it, the base that the snow sees, and the steel of its edges.
DECK = (28, 132, 142, 255)
DECK_LIT = (70, 176, 182, 255)
DECK_DARK = (18, 92, 104, 255)
STRIPE = (240, 196, 72, 255)
NOSE = (214, 48, 44, 255)
BASE = (176, 182, 194, 255)
BASE_DARK = (150, 154, 164, 255)
EDGE = (52, 54, 62, 255)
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
	# One uninterrupted graphic covers the entire curved deck, including both tips.
	# Opaque padding around each strip also covers UV endpoints and texture filtering.
	fill(picture, 0, 0, 17, 33, DECK)
	fill(picture, 17, 0, 17, 33, BASE)
	fill(picture, 35, 0, 4, 33, EDGE)
	fill(picture, 1, 0, 2, 33, DECK_DARK)
	fill(picture, 13, 0, 2, 33, DECK_DARK)
	fill(picture, 7, 0, 2, 33, DECK_LIT)
	fill(picture, 0, 0, 17, 5, NOSE)
	for across in range(1, 16):
		fill(picture, across, 10 + across // 3, 1, 2, STRIPE)
	fill(picture, 18, 0, 1, 33, BASE_DARK)
	fill(picture, 31, 0, 2, 33, BASE_DARK)
	# Retain the old cube region for resource compatibility; new bindings use the material swatches.
	box(picture, 0, 36, 8, 1, 3, STRAP, STRAP, STRAP)
	fill(picture, 3, 37, 8, 1, STRAP_LIT)
	return swatches(picture)


# The board as it leans in a corner, nose up and to the right: lit along one side and edged along the other.
ITEM = (
	"................",
	"............RR..",
	"...........RRRe.",
	"..........LDRRe.",
	".........LDDDe..",
	"........LSSDe...",
	".......LDYDe....",
	"......LDYDe.....",
	".....LSSDe......",
	"....LDDDe.......",
	"...LDDDe........",
	"..LDDDe.........",
	".LDDDe..........",
	".LDDe...........",
	"..ee............",
	"................",
)
INKS = {"L": DECK_LIT, "D": DECK, "e": EDGE, "R": NOSE, "S": STRAP, "Y": STRIPE}


def item():
	picture = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
	for y, row in enumerate(ITEM):
		for x, ink in enumerate(row):
			if ink in INKS:
				picture.putpixel((x, y), INKS[ink])
	return picture


if __name__ == "__main__":
	entity().save(OUT / "entity/snowboard.png")
	item().save(OUT / "item/snowboard.png")
