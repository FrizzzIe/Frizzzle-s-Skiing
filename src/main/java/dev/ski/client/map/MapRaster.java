package dev.ski.client.map;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import dev.ski.core.terrain.Surface;
import dev.ski.network.MapPayload;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

/** CPU-only modern alpine shaded relief, prepared on the map worker before a texture is uploaded. */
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

	/** Modern alpine hypsometric ramp: deep fjord slate -> glacial teal -> sage -> silver mist -> frost -> summit snow. */
	private static final int[] HEIGHT_COLOURS = {0x2E536E, 0x4B828E, 0x7AA998, 0xB6CBBF, 0xDBE8F2, 0xF6FAFD};
	private static final int LUT_SIZE = 1024;
	private static final Surface[] SURFACES = Surface.values();
	private static final int[] SURFACE_COLOURS = new int[SURFACES.length];
	static {
		for (int i = 0; i < SURFACES.length; i++) SURFACE_COLOURS[i] = colour(SURFACES[i]);
	}

	/** Unexplored canvas slate, shared with MapHud backdrop. */
	static final int UNSEEN = 0x161B23;
	private static final int UNSEEN_ABGR = 0xFF000000 | (UNSEEN & 0xFF) << 16 | (UNSEEN & 0xFF00) | (UNSEEN >> 16);

	/** Modern glacial water tones (deep interior, shallow coastal shelf, crisp shoreline edge). */
	private static final int WATER_DEEP = 0x3A7EC2;
	private static final int WATER_SHALLOW = 0x569DD6;
	private static final int WATER_SHORE = 0x2B6399;

	/** Alpine pine/spruce canopy tints (crisp cool spruce on snow, richer pine on grass/rock, subtle tint in elevation mode). */
	private static final float TREE_SNOW_R = 0x52, TREE_SNOW_G = 0x82, TREE_SNOW_B = 0x6A;
	private static final float TREE_LAND_R = 0x3B, TREE_LAND_G = 0x6A, TREE_LAND_B = 0x4E;
	private static final float TREE_ELEV_R = 0x35, TREE_ELEV_G = 0x66, TREE_ELEV_B = 0x4E;

	/** Cartographic contour line ink colours (cool alpine slate rather than muddy black). */
	private static final float CONTOUR_SURF_R = 0x34, CONTOUR_SURF_G = 0x4E, CONTOUR_SURF_B = 0x68;
	private static final float CONTOUR_ELEV_R = 0x22, CONTOUR_ELEV_G = 0x3A, CONTOUR_ELEV_B = 0x50;

	/** Swiss-style dual directional light vectors (primary NW key + oblique WNW cross-fill). */
	private static final float L1_X = -0.6004F, L1_Y = 0.5604F, L1_Z = -0.5704F;
	private static final float L2_X = -0.7800F, L2_Y = 0.5800F, L2_Z = 0.2350F;
	private static final float FLAT_ILLUM = 0.74F * L1_Y + 0.26F * L2_Y;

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

	private static float smoothstep(float edge0, float edge1, float x) {
		float t = Mth.clamp((x - edge0) / (edge1 - edge0), 0F, 1F);
		return t * t * (3F - 2F * t);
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

	/** The colour of ground with something on it, as red, green and blue. */
	private static int colour(Surface surface) {
		return switch (surface) {
			case SNOW -> 0xF3F7FB;
			case POWDER -> 0xE1EEFA;
			case ICE -> 0x95CFE9;
			case GRASS -> 0x7EB079;
			case NONE -> 0x9CA4AE;
			case WATER -> WATER_DEEP;
			case LAVA -> 0xE66A2B;
		};
	}

	/**
	 * The picture of a map, a dot of it to a cell: modern alpine colours, Swiss-style warm/cool shaded relief,
	 * crisp glacial shorelines, and anti-aliased sub-pixel contour lines.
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
		float invMajor = 1F / (every * 5F);
		int scaleLevel = Integer.numberOfTrailingZeros(scale);
		float reliefScale = (1.0F + 0.12F * Math.max(0, scaleLevel - 1)) / scale;
		int[] image = new int[side * side];
		if (side >= 513) {
			IntStream.range(0, side).parallel().forEach(z ->
					drawRow(map, style, elevation, lut, invSpan, side, reliefScale, every, invEvery, invMajor, z, image));
		} else {
			for (int z = 0; z < side; z++) {
				drawRow(map, style, elevation, lut, invSpan, side, reliefScale, every, invEvery, invMajor, z, image);
			}
		}
		return image;
	}

	private static void drawRow(MapPayload map, Style style, boolean elevation, @Nullable int[] lut, float invSpan,
			int side, float reliefScale, int every, float invEvery, float invMajor, int z, int[] image) {
		int rowOffset = z * side;
		boolean hasN = z > 0;
		boolean hasS = z < side - 1;
		int northRow = rowOffset - side;
		int southRow = rowOffset + side;

		for (int x = 0; x < side; x++) {
			int cell = rowOffset + x;
			if (!map.seen(cell)) {
				image[cell] = UNSEEN_ABGR;
				continue;
			}

			boolean hasW = x > 0;
			boolean hasE = x < side - 1;

			if (map.wet(cell)) {
				int water = waterColour(map, x, rowOffset, northRow, southRow, hasW, hasE, hasN, hasS);
				image[cell] = 0xFF000000
						| (water & 0xFF) << 16
						| (water & 0xFF00)
						| ((water >> 16) & 0xFF);
				continue;
			}

			Surface surface = map.surface(cell);
			int colour;
			if (elevation) {
				int lutIdx = Mth.clamp((int) ((map.height(cell) - style.low) * invSpan + 0.5F), 0, LUT_SIZE);
				colour = lut[lutIdx];
			} else {
				colour = SURFACE_COLOURS[surface.ordinal()];
			}
			float red = (colour >> 16) & 0xFF;
			float green = (colour >> 8) & 0xFF;
			float blue = colour & 0xFF;

			if (map.trees(cell)) {
				int density = countTrees(map, x, rowOffset, northRow, southRow, hasW, hasE, hasN, hasS);
				if (elevation) {
					float mix = 0.13F + 0.08F * (density / 9F);
					red += mix * (TREE_ELEV_R - red);
					green += mix * (TREE_ELEV_G - green);
					blue += mix * (TREE_ELEV_B - blue);
				} else {
					float mix = 0.28F + 0.20F * (density / 9F);
					boolean snowy = surface == Surface.SNOW || surface == Surface.POWDER || surface == Surface.ICE;
					float tr = snowy ? TREE_SNOW_R : TREE_LAND_R;
					float tg = snowy ? TREE_SNOW_G : TREE_LAND_G;
					float tb = snowy ? TREE_SNOW_B : TREE_LAND_B;
					red += mix * (tr - red);
					green += mix * (tg - green);
					blue += mix * (tb - blue);
				}
			}

			// 3x3 Horn kernel height samples; missing or wet neighbours fall back smoothly to avoid border halos.
			float hC = map.height(cell);
			float hW = hasW && dry(map, cell - 1) ? map.height(cell - 1) : hC;
			float hE = hasE && dry(map, cell + 1) ? map.height(cell + 1) : hC;
			float hN = hasN && dry(map, northRow + x) ? map.height(northRow + x) : hC;
			float hS = hasS && dry(map, southRow + x) ? map.height(southRow + x) : hC;
			float hNW = hasN && hasW && dry(map, northRow + x - 1) ? map.height(northRow + x - 1) : 0.5F * (hN + hW);
			float hNE = hasN && hasE && dry(map, northRow + x + 1) ? map.height(northRow + x + 1) : 0.5F * (hN + hE);
			float hSW = hasS && hasW && dry(map, southRow + x - 1) ? map.height(southRow + x - 1) : 0.5F * (hS + hW);
			float hSE = hasS && hasE && dry(map, southRow + x + 1) ? map.height(southRow + x + 1) : 0.5F * (hS + hE);

			float gxCell = ((hNE + 2F * hE + hSE) - (hNW + 2F * hW + hSW)) * 0.125F;
			float gzCell = ((hSW + 2F * hS + hSE) - (hNW + 2F * hN + hNE)) * 0.125F;

			// Normalized surface normal and Swiss dual-directional hillshading.
			float sx = gxCell * reliefScale;
			float sz = gzCell * reliefScale;
			float invLen = 1F / (float) Math.sqrt(sx * sx + 1F + sz * sz);
			float nx = -sx * invLen;
			float ny = invLen;
			float nz = -sz * invLen;

			float dot1 = nx * L1_X + ny * L1_Y + nz * L1_Z;
			float dot2 = nx * L2_X + ny * L2_Y + nz * L2_Z;
			float rel = (0.74F * dot1 + 0.26F * dot2) - FLAT_ILLUM;
			float steepAo = elevation ? (0.91F + 0.09F * ny) : (0.86F + 0.14F * ny);
			float strength = elevation ? 0.68F : 1.0F;

			// Flat ground stays luminous; sunlit slopes warm subtly; shadowed slopes shift toward cool glacial blue.
			if (rel >= 0F) {
				float sun = Mth.clamp(rel * 1.35F * strength, 0F, 0.45F);
				float lift = sun * 0.22F;
				float gain = (0.985F + sun * 0.14F) * steepAo;
				red = red * gain + lift * (255F - red);
				green = green * (gain + 0.004F) + lift * (253F - green);
				blue = blue * (gain + 0.010F) + lift * (246F - blue);
			} else {
				float shade = Mth.clamp(-rel * 1.18F * strength, 0F, 0.78F);
				red *= (0.985F - shade * 0.41F) * steepAo;
				green *= (0.990F - shade * 0.31F) * steepAo;
				blue *= (1.000F - shade * 0.18F) * steepAo;
			}

			// Gradient-normalized anti-aliased sub-pixel contours with flat-plateau guard and steep-cliff de-cluttering.
			float gradCell = (float) Math.sqrt(gxCell * gxCell + gzCell * gzCell);
			if (gradCell > 0.02F) {
				float slopePresence = smoothstep(0.02F, 0.16F, gradCell);
				float invGrad = 1F / Math.max(gradCell, 0.04F);

				float uMinor = hC * invEvery;
				float distMinor = Math.abs(uMinor - Math.round(uMinor)) * every * invGrad;
				float minorLine = 1F - smoothstep(0.18F, 0.85F, distMinor);
				float minorCrowd = 1F - smoothstep(0.45F, 1.12F, gradCell * invEvery);
				float minorAlpha = minorLine * minorCrowd * slopePresence * (elevation ? 0.22F : 0.17F);

				float uMajor = hC * invMajor;
				float distMajor = Math.abs(uMajor - Math.round(uMajor)) * (every * 5F) * invGrad;
				float majorLine = 1F - smoothstep(0.30F, 1.05F, distMajor);
				float majorCrowd = 1F - smoothstep(0.65F, 1.45F, gradCell * invMajor);
				float majorAlpha = majorLine * majorCrowd * slopePresence * (elevation ? 0.48F : 0.38F);

				float contourAlpha = Math.max(minorAlpha, majorAlpha);
				if (contourAlpha > 0.003F) {
					float inkR = elevation ? CONTOUR_ELEV_R : CONTOUR_SURF_R;
					float inkG = elevation ? CONTOUR_ELEV_G : CONTOUR_SURF_G;
					float inkB = elevation ? CONTOUR_ELEV_B : CONTOUR_SURF_B;
					red += contourAlpha * (inkR - red);
					green += contourAlpha * (inkG - green);
					blue += contourAlpha * (inkB - blue);
				}
			}

			int r = Mth.clamp(Math.round(red), 0, 255);
			int g = Mth.clamp(Math.round(green), 0, 255);
			int b = Mth.clamp(Math.round(blue), 0, 255);
			image[cell] = 0xFF000000 | (b << 16) | (g << 8) | r;
		}
	}

	private static int waterColour(MapPayload map, int x, int rowOffset, int northRow, int southRow,
			boolean hasW, boolean hasE, boolean hasN, boolean hasS) {
		boolean cardinalShore = (hasW && dry(map, rowOffset + x - 1))
				|| (hasE && dry(map, rowOffset + x + 1))
				|| (hasN && dry(map, northRow + x))
				|| (hasS && dry(map, southRow + x));
		if (cardinalShore) {
			return WATER_SHORE;
		}
		boolean diagShore = (hasN && hasW && dry(map, northRow + x - 1))
				|| (hasN && hasE && dry(map, northRow + x + 1))
				|| (hasS && hasW && dry(map, southRow + x - 1))
				|| (hasS && hasE && dry(map, southRow + x + 1));
		if (diagShore) {
			return WATER_SHALLOW;
		}
		return WATER_DEEP;
	}

	private static int countTrees(MapPayload map, int x, int rowOffset, int northRow, int southRow,
			boolean hasW, boolean hasE, boolean hasN, boolean hasS) {
		int count = 1;
		if (hasW && map.trees(rowOffset + x - 1)) count++;
		if (hasE && map.trees(rowOffset + x + 1)) count++;
		if (hasN) {
			if (map.trees(northRow + x)) count++;
			if (hasW && map.trees(northRow + x - 1)) count++;
			if (hasE && map.trees(northRow + x + 1)) count++;
		}
		if (hasS) {
			if (map.trees(southRow + x)) count++;
			if (hasW && map.trees(southRow + x - 1)) count++;
			if (hasE && map.trees(southRow + x + 1)) count++;
		}
		return count;
	}
}
