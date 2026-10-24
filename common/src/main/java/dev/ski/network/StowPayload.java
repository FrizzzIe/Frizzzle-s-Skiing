package dev.ski.network;

import dev.ski.Ski;
import dev.ski.rider.GearItem;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Sent by a client whose player wants out of their skis, or back into them. See {@link GearItem#toggle}. */
public record StowPayload() implements CustomPacketPayload {
	public static final StowPayload INSTANCE = new StowPayload();
	public static final Type<StowPayload> TYPE = new Type<>(Ski.id("stow"));
	public static final StreamCodec<ByteBuf, StowPayload> CODEC = StreamCodec.unit(INSTANCE);

	@Override
	public Type<StowPayload> type() {
		return TYPE;
	}
}
