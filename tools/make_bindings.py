"""Write deterministic material swatches for the 3D bindings into the entity atlases."""
from pathlib import Path
from PIL import Image, ImageDraw

MATERIALS = ((32, 35, 42, 255), (65, 70, 82, 255), (18, 20, 25, 255),
             (156, 164, 180, 255), (103, 113, 130, 255), (181, 139, 73, 255))
OUT = Path(__file__).resolve().parent.parent / "common/src/main/resources/assets/ski/textures/entity"


def swatches(picture):
    draw = ImageDraw.Draw(picture)
    for material, color in enumerate(MATERIALS):
        x, y = 1 + 2 * (material % 4), 43 + 2 * (material // 4)
        draw.rectangle((x, y, x + 1, y + 1), fill=color)
    return picture


if __name__ == "__main__":
    for name in ("skis", "snowboard"):
        path = OUT / f"{name}.png"
        with Image.open(path) as picture:
            swatches(picture.convert("RGBA")).save(path)
