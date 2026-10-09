package dev.ski;

import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/** Optional profile-aware channel; the original ask/way wire format remains compatible. */
public record SkiProfileAskPayload(int request, SkiRoute.Mode mode, SkiAskPayload ask) implements CustomPacketPayload {
	public static final Type<SkiProfileAskPayload> TYPE = new Type<>(Ski.id("profile_ask"));
	public static final StreamCodec<FriendlyByteBuf, SkiProfileAskPayload> CODEC = StreamCodec.ofMember(SkiProfileAskPayload::write, SkiProfileAskPayload::read);

	private static SkiProfileAskPayload read(FriendlyByteBuf buffer) {
		return new SkiProfileAskPayload(buffer.readVarInt(), SkiRoute.Mode.fromId(buffer.readVarInt()), SkiAskPayload.CODEC.decode(buffer));
	}

	private void write(FriendlyByteBuf buffer) {
		buffer.writeVarInt(request).writeVarInt(mode.ordinal());
		SkiAskPayload.CODEC.encode(buffer, ask);
	}

	public void answer(ServerPlayer player, Consumer<SkiProfileWayPayload> reply) {
		ask.answer(player, mode, way -> reply.accept(new SkiProfileWayPayload(request, mode, way)));
	}

	@Override public Type<SkiProfileAskPayload> type() { return TYPE; }
}
