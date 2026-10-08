package dev.ski;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** A server terrain fallback for one client route job; independent of map requests. */
public record SkiPlanTerrainPayload(int request, SkiMapPayload map) implements CustomPacketPayload {
	public static final Type<SkiPlanTerrainPayload> TYPE = new Type<>(Ski.id("plan_terrain"));
	public static final StreamCodec<FriendlyByteBuf, SkiPlanTerrainPayload> CODEC = StreamCodec.ofMember(SkiPlanTerrainPayload::write, SkiPlanTerrainPayload::read);

	private void write(FriendlyByteBuf buffer) {
		if (map.side() > 513) throw new IllegalArgumentException("Route terrain exceeds the network limit");
		buffer.writeInt(request).writeInt(map.fromX()).writeInt(map.fromZ()).writeVarInt(map.scale()).writeVarInt(map.side());
		// Three bytes per cell stay below 1 MiB even if every height delta would need an escape.
		for (short height : map.height()) buffer.writeShort(height);
		buffer.writeBytes(map.land());
	}

	private static SkiPlanTerrainPayload read(FriendlyByteBuf buffer) {
		int request = buffer.readInt(), x = buffer.readInt(), z = buffer.readInt(), scale = buffer.readVarInt(), side = buffer.readVarInt();
		if (side < 1 || side > 513 || scale < 2 || scale > 32 || Integer.bitCount(scale) != 1) throw new DecoderException("Invalid route terrain dimensions");
		short[] heights = new short[side * side];
		byte[] land = new byte[heights.length];
		for (int cell = 0; cell < heights.length; cell++) heights[cell] = buffer.readShort();
		buffer.readBytes(land);
		return new SkiPlanTerrainPayload(request, new SkiMapPayload(x, z, scale, side, heights, land));
	}

	@Override
	public Type<SkiPlanTerrainPayload> type() { return TYPE; }
}
