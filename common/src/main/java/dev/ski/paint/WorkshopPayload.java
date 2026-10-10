package dev.ski.paint;

import dev.ski.Ski;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record WorkshopPayload(
        int menu, int revision, int batch, int operation, int part, int total, byte[] data)
        implements CustomPacketPayload {
    public static final int PART_SIZE = 24000;
    public static final Type<WorkshopPayload> TYPE = new Type<>(Ski.id("workshop_edit"));
    public static final StreamCodec<FriendlyByteBuf, WorkshopPayload> CODEC =
            StreamCodec.of(
                    (b, p) -> {
                        b.writeVarInt(p.menu);
                        b.writeVarInt(p.revision);
                        b.writeInt(p.batch);
                        b.writeByte(p.operation);
                        b.writeByte(p.part);
                        b.writeByte(p.total);
                        b.writeByteArray(p.data);
                    },
                    b -> {
                        int menu = b.readVarInt(),
                                revision = b.readVarInt(),
                                batch = b.readInt(),
                                op = b.readUnsignedByte(),
                                part = b.readUnsignedByte(),
                                total = b.readUnsignedByte();
                        if (op > 2 || total < 1 || total > 9 || part >= total)
                            throw new IllegalArgumentException("Invalid workshop packet");
                        return new WorkshopPayload(
                                menu, revision, batch, op, part, total, b.readByteArray(PART_SIZE));
                    });

    @Override
    public Type<WorkshopPayload> type() {
        return TYPE;
    }
}
