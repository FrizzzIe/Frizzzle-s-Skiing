package dev.ski.paint;

import dev.ski.Ski;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;

public record ToolPayload(boolean offhand, int color, int radius, int opacity)
        implements CustomPacketPayload {
    public static final Type<ToolPayload> TYPE = new Type<>(Ski.id("paint_tool"));
    public static final StreamCodec<FriendlyByteBuf, ToolPayload> CODEC =
            StreamCodec.of(
                    (b, p) -> {
                        b.writeBoolean(p.offhand);
                        b.writeInt(p.color);
                        b.writeByte(p.radius);
                        b.writeByte(p.opacity);
                    },
                    b ->
                            new ToolPayload(
                                    b.readBoolean(),
                                    b.readInt(),
                                    b.readUnsignedByte(),
                                    b.readUnsignedByte()));

    public void apply(Player p) {
        var stack = p.getItemInHand(offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        if (!p.isSpectator() && !p.isUsingItem() && stack.getItem() instanceof PaintTool)
            PaintTool.settings(stack, color, radius, opacity);
    }

    @Override
    public Type<ToolPayload> type() {
        return TYPE;
    }
}
