package dev.ski.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import dev.ski.SkiState;
import dev.ski.SkisItem;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;

/** The skis on a player's feet. */
public class SkiLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
	public SkiLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
		super(parent);
	}

	@Override
	public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player, float limbSwing, float limbSwingAmount,
			float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
		if (!SkisItem.wornBy(player) || player.isInvisible()) {
			return;
		}
		SkiPose stance = SkiPose.of(SkiState.of(player), partialTick);
		VertexConsumer consumer = buffers.getBuffer(SkiModel.renderType());
		PlayerModel<AbstractClientPlayer> model = getParentModel();
		render(pose, consumer, light, model.rightLeg, -stance.toeIn(), stance.skiPitch());
		render(pose, consumer, light, model.leftLeg, stance.toeIn(), stance.skiPitch());
	}

	private static void render(PoseStack pose, VertexConsumer consumer, int light, ModelPart leg, float yaw, float pitch) {
		SkiModel.render(pose, consumer, light, leg.x, leg.y, leg.z, leg.xRot, leg.yRot, leg.zRot, yaw, pitch);
	}
}
