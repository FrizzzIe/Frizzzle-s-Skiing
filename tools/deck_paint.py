"""
The default paint of both decks, "glacier": a navy top with one teal slash at each end, a light pinstripe at the nose
only so front and back stay apart, a teal base, and silver steel. Shared by make_snowboard.py and make_skis.py.

The atlases are 512 x 1024, the size the workshop paints custom boards at, so the slash reads as a line and not as
three texels. Everything is still laid out in the 64 x 64 coordinates the models use, scaled up.
"""

import math

from PIL import Image

SIZE = (512, 1024)

NAVY = (21, 41, 59, 255)
TEAL = (35, 169, 158, 255)
PIN = (155, 230, 217, 255)
BASE = (27, 138, 131, 255)
STEEL = (180, 190, 197, 255)
OUTLINE = (11, 22, 32, 255)
# The poles: a navy shaft lit along one side, a teal band and grip cap, a near-black grip and basket.
SHAFT_LIT = (48, 78, 102, 255)
GRIP = (16, 28, 40, 255)

# The outline of each deck, as DeckMesh and BoardRaster have it: half widths at the waist and the shoulder.
BOARD = dict(shoulder=11.5, wide=3.65, waist=3.2)
SKI = dict(shoulder=13.2, wide=1.65, waist=1.35)
SLOPE = 0.55


def half_width(shape, s):
	a = abs(s)
	if a > 15:
		return -1
	if a <= shape["shoulder"]:
		t = a / shape["shoulder"]
		return shape["waist"] + (shape["wide"] - shape["waist"]) * (2 * t * t - t ** 4)
	t = min(1, (a - shape["shoulder"]) / (15 - shape["shoulder"]))
	return shape["wide"] * math.sqrt(max(0, 1 - t * t))


def top(s, w):
	"""s runs from the tail (-15) to the nose (15), w across the deck. The slashes turn into each other at 180 degrees."""
	side = 1 if s >= 0 else -1
	d = side * (s + SLOPE * w)
	if 8.6 <= d < 11.4:
		return TEAL
	if s > 0 and 12.1 <= d < 12.8:
		return PIN
	return NAVY


def base(s, w):
	d = abs(s + SLOPE * w)
	if d < 2.6:
		return NAVY
	if 3.1 <= d < 3.6:
		return PIN
	return BASE


def upscale(picture):
	return picture.convert("RGBA").resize(SIZE, Image.NEAREST) if picture.size != SIZE else picture.convert("RGBA")


def strip(picture, x0, x1, y0, y1, colour):
	"""Paints the 64-unit rectangle [x0, x1) x [y0, y1); colour(u, v) gets the centre of each atlas texel in 64 units."""
	sx, sy = picture.width / 64, picture.height / 64
	for y in range(round(y0 * sy), round(y1 * sy)):
		for x in range(round(x0 * sx), round(x1 * sx)):
			picture.putpixel((x, y), colour((x + 0.5) / sx, (y + 0.5) / sy))


def paint_board(picture):
	# DeckMesh: u = 1 + across * 14 (base from 18), v = 1 + along * 30, z = -15 at v = 1; the nose is at -z.
	def deck(u, v, offset, paint):
		w = ((u - offset) / 14 - 0.5) * 7.3
		return paint(-(v - 16), w)
	strip(picture, 0, 17, 0, 33, lambda u, v: deck(u, v, 1, top))
	strip(picture, 17, 34, 0, 33, lambda u, v: deck(u, v, 18, base))
	strip(picture, 35, 39, 0, 33, lambda u, v: STEEL)
	return picture


def paint_skis(picture):
	# DeckMesh: u = 26 + across * 3 (base from 29), v = along * 26. Row 26 is left alone: the edges sample it.
	def deck(u, v, offset, paint):
		w = ((u - offset) / 3 - 0.5) * 3.3
		return paint(-(v / 26 * 30 - 15), w)
	strip(picture, 26, 29, 0, 26, lambda u, v: deck(u, v, 26, top))
	strip(picture, 29, 32, 0, 26, lambda u, v: deck(u, v, 29, base))
	return picture


def icon(board):
	"""The deck as it leans in a slot, nose up and to the right, with a dark rim as items have."""
	picture = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
	c, hit = 7.5, {}
	for y in range(16):
		for x in range(16):
			a, b = ((x - c) - (y - c)) / math.sqrt(2), ((x - c) + (y - c)) / math.sqrt(2)
			s = a / 9.4 * 15
			if board:
				h = half_width(BOARD, s)
				reach = h / 3.65 * 2.2
				if h >= 0 and abs(b) <= reach:
					hit[x, y] = top(s, b / reach * h)
			else:
				for centre in (-2.1, 2.1):
					h = half_width(SKI, s)
					reach, d = h / 1.65 * 0.9, b - centre
					if h >= 0 and abs(d) <= reach:
						hit[x, y] = top(s, (-d if centre < 0 else d) / reach * h)
	for y in range(16):
		for x in range(16):
			if (x, y) in hit:
				picture.putpixel((x, y), hit[x, y])
			elif any(n in hit for n in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1))):
				picture.putpixel((x, y), OUTLINE)
	return picture
