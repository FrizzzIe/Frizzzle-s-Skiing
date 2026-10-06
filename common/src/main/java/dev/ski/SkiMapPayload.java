package dev.ski;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.Level;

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
	/** What there is in a cell is kept in so many bits of it, and which surface it has above them. */
	private static final int KIND = 7, SURFACE = 3;
	/** Sent in place of how much higher a cell is than the one before it, where that is more than there is room to say: how high it is comes after. */
	private static final int CLIFF = Byte.MIN_VALUE;
	private static final SkiTerrain.Surface[] SURFACES = SkiTerrain.Surface.values();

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
		SkiMapPayload map = new SkiMapPayload(country.fromX, country.fromZ, country.scale, country.side);
		for (int cell = 0; cell < map.height.length; cell++) {
			// What has not been seen is put down as no higher or lower than what is next to it, which is the least to send.
			map.height[cell] = country.kind[cell] != SkiRoute.UNSEEN ? (short) Math.round(country.height[cell] * 2)
					: cell % map.side != 0 ? map.height[cell - 1] : cell >= map.side ? map.height[cell - map.side] : 0;
			map.land[cell] = (byte) (country.kind[cell] | country.surface[cell] << SURFACE);
		}
		return map;
	}

	/**
	 * The map of the country around a place as far as the world is there to be seen, for a client that has no
	 * server to ask who would make one.
	 */
	public static SkiMapPayload seen(Level level, SkiMapAskPayload asked) {
		SkiRoute.Ground country = new SkiRoute.Ground(asked.x(), asked.z(), asked.half() * asked.scale(), asked.scale());
		country.survey(level, System.nanoTime() + 1_000_000_000L);
		return of(country);
	}

	/** How high the ground is in a cell, in blocks. */
	public float height(int cell) {
		return height[cell] / 2F;
	}

	/** Whether anything is known of a cell. */
	public boolean seen(int cell) {
		return (land[cell] & KIND) != SkiRoute.UNSEEN;
	}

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
		return SURFACES[Math.floorMod(land[cell] >> SURFACE, SURFACES.length)];
	}

	@Override
	public Type<SkiMapPayload> type() {
		return TYPE;
	}
}
