package dev.ski;

import java.util.Arrays;

import org.jetbrains.annotations.Nullable;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * A map of some country, as a server makes it out for a player who sent a {@link SkiMapAskPayload}: how high
 * the ground is in each cell of it and what is there, which is as much as the ways through it are found by.
 *
 * @param fromX  the block that the first cell is from; and so {@code fromZ}
 * @param scale  how many blocks there are to the side of a cell
 * @param side   how many cells there are to a side of it
 * @param height how high the ground is in each cell, in halves of a block
 * @param land   what is there: see {@link #seen}, {@link #wet}, {@link #trees} and {@link #surface}
 */
public record SkiMapPayload(int fromX, int fromZ, int scale, int side, short[] height, byte[] land) implements CustomPacketPayload {
	public static final Type<SkiMapPayload> TYPE = new Type<>(Ski.id("map"));
	public static final StreamCodec<FriendlyByteBuf, SkiMapPayload> CODEC = StreamCodec.ofMember(SkiMapPayload::write, SkiMapPayload::new);

	/** No map has more cells to a side than this. */
	private static final int SIDE_MOST = 2 * SkiMapAskPayload.HALF_MOST + 1;
	/** A client can compose a denser display from its atlas; network maps remain bounded by SIDE_MOST. */
	private static final int DISPLAY_SIDE_MOST = 4 * SIDE_MOST;
	/** What there is in a cell is kept in so many bits of it, and which surface it has above them. */
	private static final int KIND = 7, SURFACE = 3;
	private static final int CACHED = 0x80;
	/** Sent in place of how much higher a cell is than the one before it, where that is more than there is room to say: how high it is comes after. */
	private static final int CLIFF = Byte.MIN_VALUE;
	private static final SkiTerrain.Surface[] SURFACES = SkiTerrain.Surface.values();

	public SkiMapPayload {
		if (scale < 1 || scale > SkiMapAskPayload.SCALE_MOST || Integer.bitCount(scale) != 1 || side < 1 || side > DISPLAY_SIDE_MOST
				|| height.length != side * side || land.length != side * side) {
			throw new IllegalArgumentException("Invalid map dimensions");
		}
	}

	private SkiMapPayload(int fromX, int fromZ, int scale, int side) {
		this(fromX, fromZ, scale, side, new short[side * side], new byte[side * side]);
	}

	private SkiMapPayload(FriendlyByteBuf buffer) {
		this(buffer.readInt(), buffer.readInt(), buffer.readVarInt(), sized(buffer.readVarInt()));
		// Each row from how high its first cell is, and each cell after that from the one before it.
		for (int row = 0; row < side; row++) {
			int high = buffer.readShort();
			height[row * side] = (short) high;
			for (int cell = row * side + 1; cell < (row + 1) * side; cell++) {
				int higher = buffer.readByte();
				high = higher == CLIFF ? buffer.readShort() : high + higher;
				height[cell] = (short) high;
			}
		}
		buffer.readBytes(land);
	}

	private static int sized(int side) {
		if (side < 1 || side > SIDE_MOST) {
			throw new DecoderException("A map of " + side + " cells to a side");
		}
		return side;
	}

	private void write(FriendlyByteBuf buffer) {
		if (side > SIDE_MOST) throw new IllegalArgumentException("A display map cannot be sent over the network");
		buffer.writeInt(fromX).writeInt(fromZ);
		buffer.writeVarInt(scale).writeVarInt(side);
		for (int row = 0; row < side; row++) {
			int high = height[row * side];
			buffer.writeShort(high);
			for (int cell = row * side + 1; cell < (row + 1) * side; cell++) {
				int higher = height[cell] - high;
				high = height[cell];
				if (higher > CLIFF && higher <= Byte.MAX_VALUE) {
					buffer.writeByte(higher);
				} else {
					buffer.writeByte(CLIFF).writeShort(high);
				}
			}
		}
		buffer.writeBytes(land);
	}

	/** The map of a country that has been made out. */
	static SkiMapPayload of(SkiRoute.Ground country) {
		return of(country, null);
	}

	static SkiMapPayload of(SkiRoute.Ground country, boolean[] observed) {
		return of(country, observed, null);
	}

	static SkiMapPayload of(SkiRoute.Ground country, boolean[] observed, boolean[] cached) {
		SkiMapPayload map = new SkiMapPayload(country.fromX, country.fromZ, country.scale, country.side);
		for (int cell = 0; cell < map.height.length; cell++) {
			// What has not been seen is put down as no higher or lower than what is next to it, which is the least to send.
			map.height[cell] = country.kind[cell] != SkiRoute.UNSEEN ? (short) Math.round(country.height[cell] * 2)
					: cell % map.side != 0 ? map.height[cell - 1] : cell >= map.side ? map.height[cell - map.side] : 0;
			// Adding one complete set of surfaces preserves surface() even for older clients.
			map.land[cell] = (byte) (country.kind[cell] | (country.surface[cell] + (observed == null || observed[cell] ? SkiTerrain.Surface.LAND : 0)) << SURFACE);
			if (cached != null && cached[cell]) map.land[cell] |= (byte) CACHED;
		}
		return map;
	}

	/** Copies a finished chunk while the world thread still owns the survey; no mutable arrays escape. */
	@Nullable
	static SkiMapPayload ofChunk(SkiRoute.Ground country, int chunkX, int chunkZ) {
		int scale = country.scale;
		int firstX = Math.max(0, Math.floorDiv((chunkX << 4) - country.fromX - scale / 2 + scale - 1, scale));
		int firstZ = Math.max(0, Math.floorDiv((chunkZ << 4) - country.fromZ - scale / 2 + scale - 1, scale));
		int endX = Math.min(country.side, Math.floorDiv((chunkX << 4) + 15 - country.fromX - scale / 2, scale) + 1);
		int endZ = Math.min(country.side, Math.floorDiv((chunkZ << 4) + 15 - country.fromZ - scale / 2, scale) + 1);
		if (endX <= firstX || endZ <= firstZ) return null;
		int side = Math.max(endX - firstX, endZ - firstZ);
		SkiMapPayload map = null;
		for (int z = firstZ; z < endZ; z++) {
			for (int x = firstX; x < endX; x++) {
				int source = x + z * country.side, cell = x - firstX + (z - firstZ) * side;
				if (country.kind[source] == SkiRoute.UNSEEN) continue;
				if (map == null) {
					map = new SkiMapPayload(country.fromX + firstX * scale, country.fromZ + firstZ * scale, scale, side);
					Arrays.fill(map.land, (byte) SkiRoute.UNSEEN);
				}
				map.height[cell] = (short) Math.round(country.height[source] * 2);
				map.land[cell] = (byte) (country.kind[source] | (country.surface[source] + SkiTerrain.Surface.LAND) << SURFACE);
			}
		}
		return map;
	}

	/** Copies only a completed rectangle; square padding remains unknown. */
	static SkiMapPayload ofRegion(SkiRoute.Ground ground, boolean[] observed, int x0, int z0, int width, int height) {
		int side = Math.max(width, height);
		SkiMapPayload map = new SkiMapPayload(ground.fromX + x0 * ground.scale, ground.fromZ + z0 * ground.scale, ground.scale, side);
		Arrays.fill(map.land, (byte) SkiRoute.UNSEEN);
		for (int z = 0; z < height; z++) for (int x = 0; x < width; x++) {
			int source = x0 + x + (z0 + z) * ground.side, cell = x + z * side;
			map.height[cell] = (short) Math.round(ground.height[source] * 2);
			map.land[cell] = (byte) (ground.kind[source] | (ground.surface[source] + (observed[source] ? SkiTerrain.Surface.LAND : 0)) << SURFACE);
		}
		return map;
	}

	/** How high the ground is in a cell, in blocks. */
	public float height(int cell) {
		return height[cell] / 2F;
	}

	/** Whether anything is known of a cell. */
	public boolean seen(int cell) {
		return (land[cell] & KIND) != SkiRoute.UNSEEN;
	}

	/** Whether this cell was sampled from real blocks, rather than predicted from world generation. */
	public boolean observed(int cell) {
		return seen(cell) && ((land[cell] & 0x7F) >> SURFACE) >= SkiTerrain.Surface.LAND;
	}

	public boolean cached(int cell) { return seen(cell) && (land[cell] & CACHED) != 0; }
	public byte kind(int cell) { return (byte) (land[cell] & KIND); }

	/** Whether it is water. */
	public boolean wet(int cell) {
		return (land[cell] & KIND) == SkiRoute.WET;
	}

	/** Whether there is a tree in it, or it is among trees. */
	public boolean trees(int cell) {
		return (land[cell] & KIND) == SkiRoute.TREE || (land[cell] & KIND) == SkiRoute.WOODED;
	}

	/** What skis would be on there. */
	public SkiTerrain.Surface surface(int cell) {
		return SURFACES[((land[cell] & 0x7F) >> SURFACE) % SkiTerrain.Surface.LAND];
	}

	@Override
	public Type<SkiMapPayload> type() {
		return TYPE;
	}
}
