package dev.ski;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Sent by a client whose player wants out of their skis, or back into them. See {@link SkisItem#toggle}. */
public record SkiStowPayload() implements CustomPacketPayload {
	public static final SkiStowPayload INSTANCE = new SkiStowPayload();
	public static final Type<SkiStowPayload> TYPE = new Type<>(Ski.id("stow"));
	public static final StreamCodec<ByteBuf, SkiStowPayload> CODEC = StreamCodec.unit(INSTANCE);

	@Override
	public Type<SkiStowPayload> type() {
		return TYPE;
	}
}
