package dev.ski.paint;

import dev.ski.Ski;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record WorkshopResult(int menu, int revision, String message)
        implements CustomPacketPayload {
    public static final Type<WorkshopResult> TYPE = new Type<>(Ski.id("workshop_result"));
    public static final StreamCodec<FriendlyByteBuf, WorkshopResult> CODEC =
            StreamCodec.of(
                    (b, p) -> {
                        b.writeVarInt(p.menu);
                        b.writeVarInt(p.revision);
                        b.writeUtf(p.message, 32);
                    },
                    b -> new WorkshopResult(b.readVarInt(), b.readVarInt(), b.readUtf(32)));

    @Override
    public Type<WorkshopResult> type() {
        return TYPE;
    }
}
