package dev.ski.client.map;

import java.util.ArrayList;
import java.util.List;

import dev.ski.core.terrain.Surface;
import dev.ski.network.MapPayload;
import net.minecraft.util.Mth;

/** CPU-only shaded relief, prepared on the map worker before a texture is uploaded. */
final class MapRaster {
	enum Mode { SURFACE, ELEVATION }
	/** A fixed dimension range keeps the same altitude the same colour while panning. */
	record Style(Mode mode, int low, int high, int contourScale) {
		Style(Mode mode, int low, int high) { this(mode, low, high, 1); }
		Style {
			if (high <= low) throw new IllegalArgumentException("Invalid elevation range");
			if (contourScale < 1) throw new IllegalArgumentException("Invalid contour scale");
		}
	}
	record ContourLabel(double x, double z, int height) {}
	private static final int[] HEIGHT_COLOURS = {0x344B68, 0x688BA4, 0xADC3C8, 0xD9D3AE, 0xFFF2D6};

	static int interval(int scale) {
		// Wide cells keep about one line per cell on a 45 degree slope instead of a solid smear.
		return scale <= 2 ? 8 : scale <= 8 ? 16 : scale <= 32 ? 32 : Math.min(256, scale);
	}

	/** RGB, shared with the unshaded elevation legend. */
	static int elevation(float height, Style style) {
		float position = Mth.clamp((height - style.low) / (style.high - style.low), 0, 1) * (HEIGHT_COLOURS.length - 1);
		int index = Math.min(HEIGHT_COLOURS.length - 2, Mth.floor(position));
		int from = HEIGHT_COLOURS[index], to = HEIGHT_COLOURS[index + 1];
		float amount = position - index;
		return Math.round(Mth.lerp(amount, from >> 16, to >> 16)) << 16
				| Math.round(Mth.lerp(amount, from >> 8 & 255, to >> 8 & 255)) << 8
				| Math.round(Mth.lerp(amount, from & 255, to & 255));
	}

	private static boolean crosses(float a, float b, int every) {
		return Mth.floor(a / every) != Mth.floor(b / every);
	}

	private static boolean dry(MapPayload map, int cell) {
		return map.seen(cell) && !map.wet(cell);
	}

	/** Real major-contour crossings between sample centres; never span unknown cells or water. */
	static List<ContourLabel> labels(MapPayload map) {
		return labels(map, map.scale());
	}

	static List<ContourLabel> labels(MapPayload map, int contourScale) {
		List<ContourLabel> labels = new ArrayList<>();
		int side = map.side(), step = interval(contourScale) * 5;
		// Bound candidates to one per tile; the screen also filters by screen-space separation.
		for (int tileZ = 0; tileZ < side; tileZ += 12) {
			for (int tileX = 0; tileX < side; tileX += 12) {
				boolean found = false;
				for (int z = tileZ; z < Math.min(side, tileZ + 12) && !found; z++) {
					for (int x = tileX; x < Math.min(side, tileX + 12) && !found; x++) {
						int cell = x + z * side;
						if (!dry(map, cell)) continue;
						for (int direction = 0; direction < 2; direction++) {
							if (direction == 0 ? x + 1 >= side : z + 1 >= side) continue;
							int other = cell + (direction == 0 ? 1 : side);
							if (!dry(map, other)) continue;
							float a = map.height(cell), b = map.height(other);
							if (!crosses(a, b, step)) continue;
							int high = (Mth.floor(Math.min(a, b) / step) + 1) * step;
							double along = (high - a) / (b - a);
							labels.add(new ContourLabel(map.fromX() + (x + 0.5 + (direction == 0 ? along : 0)) * map.scale(),
									map.fromZ() + (z + 0.5 + (direction == 1 ? along : 0)) * map.scale(), high));
							found = true;
							break;
						}
					}
				}
			}
		}
		return List.copyOf(labels);
	}
	/** What has not been seen, water, and what is mixed into the colour of ground that has trees on it, and how much of it. */
	private static final int UNSEEN = 0x20252B, WATER = 0x3F6FA8, TREES = 0x244D31;
	private static final float WOODED = 0.6F;
	/** How light flat ground is, how much lighter for each block that it rises to the south and the east for a block along, and the least and the most that it gets. */
	private static final float LIT = 0.86F, LIGHTER = 0.4F, DARKEST = 0.5F, LIGHTEST = 1.12F;
	/** How much of its light ground keeps along a line of one height. */
	private static final float LINE = 0.8F;

	/** The colour of ground with something on it, as red, green and blue. */
	private static int colour(Surface surface) {
		return switch (surface) {
			case SNOW -> 0xEEF2F6;
			case POWDER -> 0xDCE7F4;
			case ICE -> 0x9CCBEA;
			case GRASS -> 0x6FA354;
			case NONE -> 0x8A8378;
			case WATER -> 0x3F76E4;
			case LAVA -> 0xD9621A;
		};
	}

	/**
	 * The picture of a map, a dot of it to a cell: in the colour of what is there, lit from the north and the
	 * west so that the lie of the land shows, and with lines along it at heights so far apart.
	 */
	static int[] draw(MapPayload map) {
		return draw(map, new Style(Mode.SURFACE, -64, 320, map.scale()));
	}

	static int[] draw(MapPayload map, Style style) {
		int side = map.side(), scale = map.scale(), every = interval(style.contourScale);
		boolean elevation = style.mode == Mode.ELEVATION;
		int[] image = new int[side * side];
		for (int z = 0; z < side; z++) {
			for (int x = 0; x < side; x++) {
				int cell = x + z * side;
				if (!map.seen(cell)) {
					image[cell] = 0xFF000000 | (UNSEEN & 0xFF) << 16 | UNSEEN & 0xFF00 | UNSEEN >> 16;
					continue;
				}
				int colour = map.wet(cell) ? WATER : elevation ? elevation(map.height(cell), style) : colour(map.surface(cell));
				float red = colour >> 16, green = colour >> 8 & 0xFF, blue = colour & 0xFF, light = 1;
				if (map.trees(cell)) {
					float mix = elevation ? 0.12F : WOODED;
					red = Mth.lerp(mix, red, TREES >> 16);
					green = Mth.lerp(mix, green, TREES >> 8 & 0xFF);
					blue = Mth.lerp(mix, blue, TREES & 0xFF);
				}
				if (!map.wet(cell)) {
					int west = x > 0 && dry(map, cell - 1) ? cell - 1 : cell, east = x < side - 1 && dry(map, cell + 1) ? cell + 1 : cell;
					int north = z > 0 && dry(map, cell - side) ? cell - side : cell, south = z < side - 1 && dry(map, cell + side) ? cell + side : cell;
					float risesEast = east == west ? 0 : (map.height(east) - map.height(west)) / ((east - west) * scale);
					float risesSouth = south == north ? 0 : (map.height(south) - map.height(north)) / ((south - north) / side * scale);
					light = elevation ? Mth.clamp(0.94F + 0.12F * (risesEast + risesSouth), 0.76F, 1.06F)
							: Mth.clamp(LIT + LIGHTER * (risesEast + risesSouth), DARKEST, LIGHTEST);
					int high = Mth.floor(map.height(cell) / every);
					if (high != Mth.floor(map.height(east) / every) || high != Mth.floor(map.height(south) / every)) {
						boolean major = crosses(map.height(cell), map.height(east), every * 5) || crosses(map.height(cell), map.height(south), every * 5);
						light *= elevation && major ? 0.58F : LINE;
					}
				}
				image[cell] = 0xFF000000 | Math.min(255, (int) (blue * light)) << 16 | Math.min(255, (int) (green * light)) << 8 | Math.min(255, (int) (red * light));
			}
		}
		return image;
	}

}
