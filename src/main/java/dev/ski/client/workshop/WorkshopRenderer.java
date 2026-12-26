package dev.ski.client.workshop;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.ski.client.render.BoardTextures;
import dev.ski.client.render.GearModel;
import dev.ski.rider.Gear;
import dev.ski.rider.GearItem;
import dev.ski.workshop.WorkshopBlock;
import dev.ski.workshop.WorkshopEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.*;
import net.minecraft.resources.ResourceLocation;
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
		if (!(stack.getItem() instanceof GearItem item)) return;
		boolean custom = BoardTextures.custom(stack);
		if (item.gear == Gear.BOARD) {
			GearModel.renderLooseBoard(
					pose,
					buffers.getBuffer(BoardTextures.type(stack, 0)),
					light,
					custom,
					hideBindings);
		} else
			for (int side = 0; side < 2; side++) {
				pose.pushPose();
				pose.translate(side == 0 ? -0.15 : 0.15, 0, 0);
				GearModel.renderLooseSki(
						pose,
						buffers.getBuffer(BoardTextures.type(stack, side)),
						light,
						custom,
						hideBindings);
				pose.popPose();
			}
	}

	public static void renderBoard(
			boolean board,
			ResourceLocation primaryTexture,
			ResourceLocation secondaryTexture,
			PoseStack pose,
			MultiBufferSource buffers,
			int light,
			boolean hideBindings) {
		if (board) {
			GearModel.renderLooseBoard(
					pose,
					buffers.getBuffer(RenderType.entityCutoutNoCull(primaryTexture)),
					light,
					true,
					hideBindings);
		} else {
			for (int side = 0; side < 2; side++) {
				pose.pushPose();
				pose.translate(side == 0 ? -0.15 : 0.15, 0, 0);
				ResourceLocation tex = side == 0 ? primaryTexture : secondaryTexture;
				GearModel.renderLooseSki(
						pose,
						buffers.getBuffer(RenderType.entityCutoutNoCull(tex)),
						light,
						true,
						hideBindings);
				pose.popPose();
			}
		}
	}

	@Override
	public boolean shouldRenderOffScreen(WorkshopEntity entity) {
		return true;
	}
}
