package dev.ski.network;

import java.util.Arrays;

import dev.ski.Ski;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Route;
import dev.ski.core.terrain.Surface;
import org.jetbrains.annotations.Nullable;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * A map of some country, as a server makes it out for a player who sent a {@link MapAskPayload}: how high
 * the ground is in each cell of it and what is there, which is as much as the ways through it are found by.
 *
 * @param fromX  the block that the first cell is from; and so {@code fromZ}
 * @param scale  how many blocks there are to the side of a cell
 * @param side   how many cells there are to a side of it
 * @param height how high the ground is in each cell, in halves of a block
 * @param land   what is there: see {@link #seen}, {@link #wet}, {@link #trees} and {@link #surface}
 */
public record MapPayload(int fromX, int fromZ, int scale, int side, short[] height, byte[] land) implements CustomPacketPayload {
	public static final Type<MapPayload> TYPE = new Type<>(Ski.id("map"));
	public static final StreamCodec<FriendlyByteBuf, MapPayload> CODEC = StreamCodec.ofMember(MapPayload::write, MapPayload::new);

	/** No map has more cells to a side than this. */
	private static final int SIDE_MOST = 2 * MapAskPayload.HALF_MOST + 1;
	/** A client can compose a denser display from its atlas; network maps remain bounded by SIDE_MOST. */
	private static final int DISPLAY_SIDE_MOST = 4 * SIDE_MOST;
	/** What there is in a cell is kept in so many bits of it, and which surface it has above them. */
	private static final int KIND = 7, SURFACE = 3;
	private static final int CACHED = 0x80;
	/** Sent in place of how much higher a cell is than the one before it, where that is more than there is room to say: how high it is comes after. */
	private static final int CLIFF = Byte.MIN_VALUE;
	private static final Surface[] SURFACES = Surface.values();

	public MapPayload {
		if (scale < 1 || scale > MapAskPayload.SCALE_MOST || Integer.bitCount(scale) != 1 || side < 1 || side > DISPLAY_SIDE_MOST
				|| height.length != side * side || land.length != side * side) {
			throw new IllegalArgumentException("Invalid map dimensions");
		}
	}

	private MapPayload(int fromX, int fromZ, int scale, int side) {
		this(fromX, fromZ, scale, side, new short[side * side], new byte[side * side]);
	}

	private MapPayload(FriendlyByteBuf buffer) {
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
	public static MapPayload of(Ground country) {
		return of(country, null);
	}

	public static MapPayload of(Ground country, boolean[] observed) {
		return of(country, observed, null);
	}

	public static MapPayload of(Ground country, boolean[] observed, boolean[] cached) {
		MapPayload map = new MapPayload(country.fromX, country.fromZ, country.scale, country.side);
		for (int cell = 0; cell < map.height.length; cell++) {
			// What has not been seen is put down as no higher or lower than what is next to it, which is the least to send.
			map.height[cell] = country.kind[cell] != Route.UNSEEN ? (short) Math.round(country.height[cell] * 2)
					: cell % map.side != 0 ? map.height[cell - 1] : cell >= map.side ? map.height[cell - map.side] : 0;
			// Adding one complete set of surfaces preserves surface() even for older clients.
			map.land[cell] = (byte) (country.kind[cell] | (country.surface[cell] + (observed == null || observed[cell] ? Surface.LAND : 0)) << SURFACE);
			if (cached != null && cached[cell]) map.land[cell] |= (byte) CACHED;
		}
		return map;
	}

	/** Copies a finished chunk while the world thread still owns the survey; no mutable arrays escape. */
	@Nullable
	public static MapPayload ofChunk(Ground country, int chunkX, int chunkZ) {
		int scale = country.scale;
		int firstX = Math.max(0, Math.floorDiv((chunkX << 4) - country.fromX - scale / 2 + scale - 1, scale));
		int firstZ = Math.max(0, Math.floorDiv((chunkZ << 4) - country.fromZ - scale / 2 + scale - 1, scale));
		int endX = Math.min(country.side, Math.floorDiv((chunkX << 4) + 15 - country.fromX - scale / 2, scale) + 1);
		int endZ = Math.min(country.side, Math.floorDiv((chunkZ << 4) + 15 - country.fromZ - scale / 2, scale) + 1);
		if (endX <= firstX || endZ <= firstZ) return null;
		int side = Math.max(endX - firstX, endZ - firstZ);
		MapPayload map = null;
		for (int z = firstZ; z < endZ; z++) {
			for (int x = firstX; x < endX; x++) {
				int source = x + z * country.side, cell = x - firstX + (z - firstZ) * side;
				if (country.kind[source] == Route.UNSEEN) continue;
				if (map == null) {
					map = new MapPayload(country.fromX + firstX * scale, country.fromZ + firstZ * scale, scale, side);
					Arrays.fill(map.land, (byte) Route.UNSEEN);
				}
				map.height[cell] = (short) Math.round(country.height[source] * 2);
				map.land[cell] = (byte) (country.kind[source] | (country.surface[source] + Surface.LAND) << SURFACE);
			}
		}
		return map;
	}

	/** Copies only a completed rectangle; square padding remains unknown. */
	public static MapPayload ofRegion(Ground ground, boolean[] observed, int x0, int z0, int width, int height) {
		return ofRegion(ground, observed, null, x0, z0, width, height);
	}

	/** Copies a completed rectangle, marking macro preview cells in band 2 of {@code land}. */
	public static MapPayload ofRegion(Ground ground, boolean[] observed, @Nullable boolean[] preview, int x0, int z0, int width, int height) {
		int side = Math.max(width, height);
		MapPayload map = new MapPayload(ground.fromX + x0 * ground.scale, ground.fromZ + z0 * ground.scale, ground.scale, side);
		Arrays.fill(map.land, (byte) Route.UNSEEN);
		for (int z = 0; z < height; z++) for (int x = 0; x < width; x++) {
			int source = x0 + x + (z0 + z) * ground.side, cell = x + z * side;
			map.height[cell] = (short) Math.round(ground.height[source] * 2);
			int band = observed[source] ? Surface.LAND : preview != null && preview[source] ? 2 * Surface.LAND : 0;
			map.land[cell] = (byte) (ground.kind[source] | (ground.surface[source] + band) << SURFACE);
		}
		return map;
	}

	/** How high the ground is in a cell, in blocks. */
	public float height(int cell) {
		return height[cell] / 2F;
	}

	/** Whether anything is known of a cell. */
	public boolean seen(int cell) {
		return (land[cell] & KIND) != Route.UNSEEN;
	}

	/** Whether this cell was sampled from real blocks, rather than predicted from world generation. */
	public boolean observed(int cell) {
		int band = (land[cell] & 0x7F) >> SURFACE;
		return seen(cell) && band >= Surface.LAND && band < 2 * Surface.LAND;
	}

	/** Whether this cell holds an instant macro preview awaiting exact terrain baking. */
	public boolean preview(int cell) {
		return seen(cell) && ((land[cell] & 0x7F) >> SURFACE) >= 2 * Surface.LAND;
	}

	public boolean cached(int cell) { return seen(cell) && (land[cell] & CACHED) != 0; }
	public byte kind(int cell) { return (byte) (land[cell] & KIND); }

	/** Whether it is water. */
	public boolean wet(int cell) {
		return (land[cell] & KIND) == Route.WET;
	}

	/** Whether there is a tree in it, or it is among trees. */
	public boolean trees(int cell) {
		return (land[cell] & KIND) == Route.TREE || (land[cell] & KIND) == Route.WOODED;
	}

	/** What skis would be on there. */
	public Surface surface(int cell) {
		return SURFACES[((land[cell] & 0x7F) >> SURFACE) % Surface.LAND];
	}

	@Override
	public Type<MapPayload> type() {
		return TYPE;
	}
}
