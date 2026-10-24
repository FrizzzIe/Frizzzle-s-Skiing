package dev.ski.network;

import dev.ski.Ski;
import dev.ski.core.route.Route;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Echoes the request token so a route from a previous profile cannot replace the current route. */
public record ProfileWayPayload(int request, Route.Mode mode, WayPayload way) implements CustomPacketPayload {
	public static final Type<ProfileWayPayload> TYPE = new Type<>(Ski.id("profile_way"));
	public static final StreamCodec<FriendlyByteBuf, ProfileWayPayload> CODEC = StreamCodec.ofMember(ProfileWayPayload::write, ProfileWayPayload::read);

	private static ProfileWayPayload read(FriendlyByteBuf buffer) {
		return new ProfileWayPayload(buffer.readVarInt(), Route.Mode.fromId(buffer.readVarInt()), WayPayload.CODEC.decode(buffer));
	}

	private void write(FriendlyByteBuf buffer) {
		buffer.writeVarInt(request).writeVarInt(mode.ordinal());
		WayPayload.CODEC.encode(buffer, way);
	}

	@Override public Type<ProfileWayPayload> type() { return TYPE; }
}
