package dev.ski.network;

import java.util.function.Consumer;
import dev.ski.Ski;
import dev.ski.core.route.Route;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/** Optional profile-aware channel; the original ask/way wire format remains compatible. */
public record ProfileAskPayload(int request, Route.Mode mode, WayAskPayload ask) implements CustomPacketPayload {
	public static final Type<ProfileAskPayload> TYPE = new Type<>(Ski.id("profile_ask"));
	public static final StreamCodec<FriendlyByteBuf, ProfileAskPayload> CODEC = StreamCodec.ofMember(ProfileAskPayload::write, ProfileAskPayload::read);

	private static ProfileAskPayload read(FriendlyByteBuf buffer) {
		return new ProfileAskPayload(buffer.readVarInt(), Route.Mode.fromId(buffer.readVarInt()), WayAskPayload.CODEC.decode(buffer));
	}

	private void write(FriendlyByteBuf buffer) {
		buffer.writeVarInt(request).writeVarInt(mode.ordinal());
		WayAskPayload.CODEC.encode(buffer, ask);
	}

	public void answer(ServerPlayer player, Consumer<ProfileWayPayload> reply) {
		ask.answer(player, mode, way -> reply.accept(new ProfileWayPayload(request, mode, way)));
	}

	@Override public Type<ProfileAskPayload> type() { return TYPE; }
}
