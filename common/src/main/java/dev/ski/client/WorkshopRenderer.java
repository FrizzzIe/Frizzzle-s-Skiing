package dev.ski.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.ski.*;
import dev.ski.paint.*;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.*;
import net.minecraft.world.item.ItemStack;

public final class WorkshopRenderer implements BlockEntityRenderer<WorkshopEntity> {
    public WorkshopRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(
            WorkshopEntity station,
            float tick,
            PoseStack pose,
            MultiBufferSource buffers,
            int light,
            int overlay) {
        if (station.isEmpty()) return;
        pose.pushPose();
        pose.translate(0.5, station.rack() ? 0.9 : 0.76, 0.5);
        pose.mulPose(
                Axis.YP.rotationDegrees(
                        -station.getBlockState().getValue(WorkshopBlock.FACING).toYRot()));
        if (station.rack()) {
            pose.translate(0, 0, 0.05);
            pose.mulPose(Axis.XP.rotationDegrees(90));
            pose.scale(0.7F, 0.7F, 0.7F);
        }
        pose.scale(1, -1, 1);
        if (station.flipped) pose.mulPose(Axis.ZP.rotationDegrees(180));
        renderBoard(station.getItem(0), pose, buffers, light, false);
        pose.popPose();
    }

    public static void renderBoard(
            ItemStack stack,
            PoseStack pose,
            MultiBufferSource buffers,
            int light,
            boolean hideBindings) {
        if (!(stack.getItem() instanceof SkisItem item)) return;
        boolean custom = BoardTextures.custom(stack);
        if (item.gear == SkiGear.BOARD) {
            SkiModel.renderLooseBoard(
                    pose,
                    buffers.getBuffer(BoardTextures.type(stack, 0)),
                    light,
                    custom,
                    hideBindings);
        } else
            for (int side = 0; side < 2; side++) {
                pose.pushPose();
                pose.translate(side == 0 ? -0.15 : 0.15, 0, 0);
                SkiModel.renderLooseSki(
                        pose,
                        buffers.getBuffer(BoardTextures.type(stack, side)),
                        light,
                        custom,
                        hideBindings);
                pose.popPose();
            }
    }

    @Override
    public boolean shouldRenderOffScreen(WorkshopEntity entity) {
        return true;
    }
}
