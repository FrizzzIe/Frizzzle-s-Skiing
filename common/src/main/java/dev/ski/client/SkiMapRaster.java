package dev.ski.client;

import dev.ski.SkiMapPayload;
import dev.ski.SkiTerrain;
import net.minecraft.util.Mth;

/** CPU-only shaded relief, prepared on the map worker before a texture is uploaded. */
final class SkiMapRaster {
	/** What has not been seen, water, and what is mixed into the colour of ground that has trees on it, and how much of it. */
	private static final int UNSEEN = 0x20252B, WATER = 0x3F6FA8, TREES = 0x244D31;
	private static final float WOODED = 0.6F;
	/** How light flat ground is, how much lighter for each block that it rises to the south and the east for a block along, and the least and the most that it gets. */
	private static final float LIT = 0.86F, LIGHTER = 0.4F, DARKEST = 0.5F, LIGHTEST = 1.12F;
	/** How much of its light ground keeps along a line of one height. */
	private static final float LINE = 0.8F;

	/** The colour of ground with something on it, as red, green and blue. */
	private static int colour(SkiTerrain.Surface surface) {
		return switch (surface) {
			case SNOW -> 0xEEF2F6;
			case POWDER -> 0xDCE7F4;
			case ICE -> 0x9CCBEA;
			case GRASS -> 0x6FA354;
			case NONE -> 0x8A8378;
		};
	}

	/**
	 * The picture of a map, a dot of it to a cell: in the colour of what is there, lit from the north and the
	 * west so that the lie of the land shows, and with lines along it at heights so far apart.
	 */
	static int[] draw(SkiMapPayload map) {
		int side = map.side(), scale = map.scale(), every = scale <= 2 ? 8 : scale <= 8 ? 16 : 32;
		int[] image = new int[side * side];
		for (int z = 0; z < side; z++) {
			for (int x = 0; x < side; x++) {
				int cell = x + z * side;
				if (!map.seen(cell)) {
					image[cell] = 0xFF000000 | (UNSEEN & 0xFF) << 16 | UNSEEN & 0xFF00 | UNSEEN >> 16;
					continue;
				}
				int colour = map.wet(cell) ? WATER : colour(map.surface(cell));
				float red = colour >> 16, green = colour >> 8 & 0xFF, blue = colour & 0xFF, light = 1;
				if (map.trees(cell)) {
					red = Mth.lerp(WOODED, red, TREES >> 16);
					green = Mth.lerp(WOODED, green, TREES >> 8 & 0xFF);
					blue = Mth.lerp(WOODED, blue, TREES & 0xFF);
				}
				if (!map.wet(cell)) {
					int west = x > 0 && map.seen(cell - 1) ? cell - 1 : cell, east = x < side - 1 && map.seen(cell + 1) ? cell + 1 : cell;
					int north = z > 0 && map.seen(cell - side) ? cell - side : cell, south = z < side - 1 && map.seen(cell + side) ? cell + side : cell;
					float risesEast = east == west ? 0 : (map.height(east) - map.height(west)) / ((east - west) * scale);
					float risesSouth = south == north ? 0 : (map.height(south) - map.height(north)) / ((south - north) / side * scale);
					light = Mth.clamp(LIT + LIGHTER * (risesEast + risesSouth), DARKEST, LIGHTEST);
					int high = Mth.floor(map.height(cell) / every);
					if (high != Mth.floor(map.height(east) / every) || high != Mth.floor(map.height(south) / every)) {
						light *= LINE;
					}
				}
				image[cell] = 0xFF000000 | Math.min(255, (int) (blue * light)) << 16 | Math.min(255, (int) (green * light)) << 8 | Math.min(255, (int) (red * light));
			}
		}
		return image;
	}

}
