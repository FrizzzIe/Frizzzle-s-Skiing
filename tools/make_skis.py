"""
Paints the default skis: the decks and the poles in the entity atlas, in the glacier paint of deck_paint.py, and the
picture that stands for the pair in a hand or a chest.

    python tools/make_skis.py

Needs Pillow. The rest of skis.png was drawn by hand and is kept as it is, only scaled up to the atlas size the first
time; the poles keep their drawing and only change colour. Running it again gives the same pictures.
"""

import pathlib

from PIL import Image

import deck_paint

OUT = pathlib.Path(__file__).resolve().parent.parent / "src/main/resources/assets/ski/textures"

# The hand-drawn colours of the poles, and what each becomes. None of the new ones is an old one, so a second run
# finds nothing left to change.
POLE_INKS = {
	(52, 54, 62, 255): deck_paint.NAVY,  # shaft
	(92, 96, 108, 255): deck_paint.SHAFT_LIT,  # its lit side
	(214, 48, 44, 255): deck_paint.TEAL,  # band and grip cap
	(176, 182, 194, 255): deck_paint.STEEL,  # tip
	(24, 24, 28, 255): deck_paint.GRIP,  # grip and basket
	(62, 64, 72, 255): deck_paint.NAVY,  # basket disc
	(150, 154, 164, 255): deck_paint.TEAL,  # basket studs
}
# Where GearModel unfolds the shaft, the grip and the basket, in 64 units.
POLE_BOXES = ((24, 32, 28, 58), (32, 32, 36, 38), (40, 32, 52, 36))


def paint_poles(picture):
	sx, sy = picture.width // 64, picture.height // 64
	for x0, y0, x1, y1 in POLE_BOXES:
		for y in range(y0 * sy, y1 * sy):
			for x in range(x0 * sx, x1 * sx):
				ink = POLE_INKS.get(picture.getpixel((x, y)))
				if ink:
					picture.putpixel((x, y), ink)
	return picture


if __name__ == "__main__":
	path = OUT / "entity/skis.png"
	with Image.open(path) as picture:
		atlas = deck_paint.upscale(picture)
	paint_poles(deck_paint.paint_skis(atlas)).save(path)
	deck_paint.icon(False).save(OUT / "item/skis.png")
