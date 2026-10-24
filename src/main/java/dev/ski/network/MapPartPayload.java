package dev.ski.network;

import dev.ski.Ski;
import org.jetbrains.annotations.Nullable;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Immutable progress for one request; a null patch marks completion. */
public record MapPartPayload(int request, @Nullable MapPayload patch) implements CustomPacketPayload {
	public static final Type<MapPartPayload> TYPE = new Type<>(Ski.id("map_part"));
	public static final StreamCodec<FriendlyByteBuf, MapPartPayload> CODEC = StreamCodec.ofMember(MapPartPayload::write, MapPartPayload::read);
	public MapPartPayload {
		if (request <= 0) throw new IllegalArgumentException("Invalid map request");
	}
	private static MapPartPayload read(FriendlyByteBuf buffer) {
		int request = buffer.readVarInt();
		return new MapPartPayload(request, buffer.readBoolean() ? MapPayload.CODEC.decode(buffer) : null);
	}
	private void write(FriendlyByteBuf buffer) {
		buffer.writeVarInt(request).writeBoolean(patch != null);
		if (patch != null) MapPayload.CODEC.encode(buffer, patch);
	}
	public boolean matches(int active, @Nullable MapAskPayload area) {
		return request == active && area != null && (patch == null || area.contains(patch));
	}
	@Override public Type<MapPartPayload> type() { return TYPE; }
}
