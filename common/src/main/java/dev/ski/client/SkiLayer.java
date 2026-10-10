package dev.ski.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import dev.ski.SkiGear;
import dev.ski.SkiState;
import dev.ski.SkisItem;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;

/** The skis on a player's feet, and the poles in their hands; or the board under both feet, which has no poles to it. */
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
		SkiPose stance = SkiPose.of(player, partialTick);
		PlayerModel<AbstractClientPlayer> model = getParentModel();
		var stack = player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.FEET);
		boolean custom = BoardTextures.custom(stack);
		if (SkiGear.of(player) == SkiGear.BOARD) {
			SkiModel.renderBoard(pose, buffers.getBuffer(BoardTextures.type(stack, 0)), light, model.rightLeg, model.leftLeg, stance.skiPitch(), custom);
			SkiModel.playerDrawn(player);
			return;
		}
		VertexConsumer consumer = buffers.getBuffer(SkiModel.renderType());
		render(pose, buffers.getBuffer(BoardTextures.type(stack, 0)), light, model.rightLeg, -stance.toeIn(), stance.skiPitch(), custom);
		render(pose, buffers.getBuffer(BoardTextures.type(stack, 1)), light, model.leftLeg, stance.toeIn(), stance.skiPitch(), custom);
		SkiModel.playerDrawn(player);
		// Poles are for standing up with. Lying down, sitting, in the water or on wings, they are wherever the skier left them.
		if (!player.isSleeping() && !player.isVisuallySwimming() && !player.isFallFlying() && !player.isPassenger()) {
			boolean right = player.getMainArm() == HumanoidArm.RIGHT;
			pole(pose, consumer, light, player, right ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND, model.rightArm, 1, stance);
			pole(pose, consumer, light, player, right ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND, model.leftArm, -1, stance);
		}
	}

	private static void pole(PoseStack pose, VertexConsumer consumer, int light, AbstractClientPlayer player, InteractionHand hand, ModelPart arm, int side,
			SkiPose stance) {
		if (arm.visible && SkiState.pole(player, hand)) {
			SkiModel.renderPole(pose, consumer, light, arm.x, arm.y, arm.z, arm.xRot, arm.yRot, arm.zRot, side, stance.poleX(), side * stance.poleZ());
		}
	}

	private static void render(PoseStack pose, VertexConsumer consumer, int light, ModelPart leg, float yaw, float pitch, boolean custom) {
		SkiModel.render(pose, consumer, light, leg.x, leg.y, leg.z, leg.xRot, leg.yRot, leg.zRot, yaw, pitch, custom);
	}
}
