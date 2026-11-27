package dev.ski.client.map;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import dev.ski.core.terrain.Surface;
import dev.ski.network.MapPayload;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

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
	private static final int LUT_SIZE = 1024;
	private static final Surface[] SURFACES = Surface.values();
	private static final int[] SURFACE_COLOURS = new int[SURFACES.length];
	static {
		for (int i = 0; i < SURFACES.length; i++) SURFACE_COLOURS[i] = colour(SURFACES[i]);
	}

	private record ElevationLut(int low, int high, int[] table) {}
	private static volatile ElevationLut lastLut;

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

	private static int[] elevationLut(Style style) {
		ElevationLut cached = lastLut;
		if (cached != null && cached.low == style.low && cached.high == style.high) return cached.table;
		int[] table = new int[LUT_SIZE + 1];
		float span = style.high - style.low;
		for (int i = 0; i <= LUT_SIZE; i++) {
			float h = style.low + (i / (float) LUT_SIZE) * span;
			table[i] = elevation(h, style);
		}
		lastLut = new ElevationLut(style.low, style.high, table);
		return table;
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
	private static final int UNSEEN_ABGR = 0xFF000000 | (UNSEEN & 0xFF) << 16 | (UNSEEN & 0xFF00) | (UNSEEN >> 16);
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
		int[] lut = elevation ? elevationLut(style) : null;
		float invSpan = elevation ? LUT_SIZE / (float) (style.high - style.low) : 0F;
		float invEvery = 1F / every;
		float invMajor = 1F / (every * 5);
		int[] image = new int[side * side];
		if (side >= 513) {
			IntStream.range(0, side).parallel().forEach(z ->
					drawRow(map, style, elevation, lut, invSpan, side, scale, every, invEvery, invMajor, z, image));
		} else {
			for (int z = 0; z < side; z++) {
				drawRow(map, style, elevation, lut, invSpan, side, scale, every, invEvery, invMajor, z, image);
			}
		}
		return image;
	}

	private static void drawRow(MapPayload map, Style style, boolean elevation, @Nullable int[] lut, float invSpan,
			int side, int scale, int every, float invEvery, float invMajor, int z, int[] image) {
		int rowOffset = z * side;
		for (int x = 0; x < side; x++) {
			int cell = rowOffset + x;
			if (!map.seen(cell)) {
				image[cell] = UNSEEN_ABGR;
				continue;
			}
			boolean isWet = map.wet(cell);
			int colour;
			if (isWet) {
				colour = WATER;
			} else if (elevation) {
				int lutIdx = Mth.clamp((int) ((map.height(cell) - style.low) * invSpan + 0.5F), 0, LUT_SIZE);
				colour = lut[lutIdx];
			} else {
				colour = SURFACE_COLOURS[map.surface(cell).ordinal()];
			}
			float red = (colour >> 16) & 0xFF, green = (colour >> 8) & 0xFF, blue = colour & 0xFF, light = 1F;
			if (map.trees(cell)) {
				float mix = elevation ? 0.12F : WOODED;
				red += mix * ((TREES >> 16) - red);
				green += mix * (((TREES >> 8) & 0xFF) - green);
				blue += mix * ((TREES & 0xFF) - blue);
			}
			if (!isWet) {
				int west = x > 0 && dry(map, cell - 1) ? cell - 1 : cell;
				int east = x < side - 1 && dry(map, cell + 1) ? cell + 1 : cell;
				int north = z > 0 && dry(map, cell - side) ? cell - side : cell;
				int south = z < side - 1 && dry(map, cell + side) ? cell + side : cell;
				float hCell = map.height(cell), hEast = map.height(east), hSouth = map.height(south);
				float risesEast = east == west ? 0F : (hEast - map.height(west)) / ((east - west) * scale);
				float risesSouth = south == north ? 0F : (hSouth - map.height(north)) / ((south - north) / side * scale);
				light = elevation ? Mth.clamp(0.94F + 0.12F * (risesEast + risesSouth), 0.76F, 1.06F)
						: Mth.clamp(LIT + LIGHTER * (risesEast + risesSouth), DARKEST, LIGHTEST);
				int high = Mth.floor(hCell * invEvery);
				if (high != Mth.floor(hEast * invEvery) || high != Mth.floor(hSouth * invEvery)) {
					int majorCell = Mth.floor(hCell * invMajor);
					boolean major = majorCell != Mth.floor(hEast * invMajor) || majorCell != Mth.floor(hSouth * invMajor);
					light *= elevation && major ? 0.58F : LINE;
				}
			}
			image[cell] = 0xFF000000
					| Math.min(255, (int) (blue * light)) << 16
					| Math.min(255, (int) (green * light)) << 8
					| Math.min(255, (int) (red * light));
		}
	}
}
