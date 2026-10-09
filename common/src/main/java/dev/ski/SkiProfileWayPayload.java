package dev.ski;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Echoes the request token so a route from a previous profile cannot replace the current route. */
public record SkiProfileWayPayload(int request, SkiRoute.Mode mode, SkiWayPayload way) implements CustomPacketPayload {
	public static final Type<SkiProfileWayPayload> TYPE = new Type<>(Ski.id("profile_way"));
	public static final StreamCodec<FriendlyByteBuf, SkiProfileWayPayload> CODEC = StreamCodec.ofMember(SkiProfileWayPayload::write, SkiProfileWayPayload::read);

	private static SkiProfileWayPayload read(FriendlyByteBuf buffer) {
		return new SkiProfileWayPayload(buffer.readVarInt(), SkiRoute.Mode.fromId(buffer.readVarInt()), SkiWayPayload.CODEC.decode(buffer));
	}

	private void write(FriendlyByteBuf buffer) {
		buffer.writeVarInt(request).writeVarInt(mode.ordinal());
		SkiWayPayload.CODEC.encode(buffer, way);
	}

	@Override public Type<SkiProfileWayPayload> type() { return TYPE; }
}
