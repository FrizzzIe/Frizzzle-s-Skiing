package dev.ski;

import org.jetbrains.annotations.Nullable;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Immutable progress for one request; a null patch marks completion. */
public record SkiMapPartPayload(int request, @Nullable SkiMapPayload patch) implements CustomPacketPayload {
	public static final Type<SkiMapPartPayload> TYPE = new Type<>(Ski.id("map_part"));
	public static final StreamCodec<FriendlyByteBuf, SkiMapPartPayload> CODEC = StreamCodec.ofMember(SkiMapPartPayload::write, SkiMapPartPayload::read);
	public SkiMapPartPayload {
		if (request <= 0) throw new IllegalArgumentException("Invalid map request");
	}
	private static SkiMapPartPayload read(FriendlyByteBuf buffer) {
		int request = buffer.readVarInt();
		return new SkiMapPartPayload(request, buffer.readBoolean() ? SkiMapPayload.CODEC.decode(buffer) : null);
	}
	private void write(FriendlyByteBuf buffer) {
		buffer.writeVarInt(request).writeBoolean(patch != null);
		if (patch != null) SkiMapPayload.CODEC.encode(buffer, patch);
	}
	public boolean matches(int active, @Nullable SkiMapAskPayload area) {
		return request == active && area != null && (patch == null || area.contains(patch));
	}
	@Override public Type<SkiMapPartPayload> type() { return TYPE; }
}
