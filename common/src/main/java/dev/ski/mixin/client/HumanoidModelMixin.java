package dev.ski.mixin.client;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.ski.SkiState;
import dev.ski.client.SkiPose;
import net.minecraft.client.model.AgeableListModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** Stands a skiing player as a skier stands. */
@Mixin(HumanoidModel.class)
public abstract class HumanoidModelMixin<T extends LivingEntity> extends AgeableListModel<T> {
	@Shadow
	@Final
	public ModelPart head;
	@Shadow
	@Final
	public ModelPart hat;
	@Shadow
	@Final
	public ModelPart body;
	@Shadow
	@Final
	public ModelPart rightArm;
	@Shadow
	@Final
	public ModelPart leftArm;
	@Shadow
	@Final
	public ModelPart rightLeg;
	@Shadow
	@Final
	public ModelPart leftLeg;
	@Shadow
	public HumanoidModel.ArmPose rightArmPose;
	@Shadow
	public HumanoidModel.ArmPose leftArmPose;

	@Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
	private void ski$stand(T entity, float limbSwing, float limbSwingAmount, float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {
		// The hand of the first-person view is drawn at no time at all.
		if (!(entity instanceof Player player) || ageInTicks == 0) {
			return;
		}
		float partialTick = Mth.clamp(ageInTicks - player.tickCount, 0, 1);
		SkiPose stance = SkiPose.of(player, partialTick);
		float amount = stance.amount();
		if (amount <= 0) {
			return;
		}

		body.xRot = Mth.lerp(amount, body.xRot, stance.body());
		body.y = Mth.lerp(amount, body.y, stance.neckY());
		head.y = Mth.lerp(amount, head.y, stance.neckY());
		// The eyes stay on where the skier is going, whichever way the body under them leans and points.
		head.xRot = Mth.clamp(head.xRot - SkiPose.lean(player, partialTick) * Mth.DEG_TO_RAD, -1.5F, 1.5F);
		head.yRot = Mth.lerp(amount, head.yRot, Mth.clamp(head.yRot, -1.3F, 1.3F));
		hat.copyFrom(head);

		ski$leg(rightLeg, stance, 1);
		ski$leg(leftLeg, stance, -1);
		boolean busy = attackTime > 0 || player.isUsingItem();
		boolean right = player.getMainArm() == HumanoidArm.RIGHT;
		ski$arm(rightArm, stance, 1, busy || rightArmPose != HumanoidModel.ArmPose.EMPTY && rightArmPose != HumanoidModel.ArmPose.ITEM,
				SkiState.pole(player, right ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND));
		ski$arm(leftArm, stance, -1, busy || leftArmPose != HumanoidModel.ArmPose.EMPTY && leftArmPose != HumanoidModel.ArmPose.ITEM,
				SkiState.pole(player, right ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND));
	}

	@Unique
	private static void ski$leg(ModelPart leg, SkiPose stance, int side) {
		float amount = stance.amount();
		leg.y = Mth.lerp(amount, leg.y, stance.hipY());
		leg.z = Mth.lerp(amount, leg.z, stance.hipZ());
		leg.xRot = Mth.lerp(amount, leg.xRot, -stance.knee());
		leg.yRot = Mth.lerp(amount, leg.yRot, 0);
		leg.zRot = Mth.lerp(amount, leg.zRot, side * stance.spread());
	}

	/**
	 * Arms go with the shoulders, and are held as on poles unless they are busy with something. One with a
	 * pole in its hand works it; one with something else in it only does as if.
	 */
	@Unique
	private static void ski$arm(ModelPart arm, SkiPose stance, int side, boolean busy, boolean pole) {
		float amount = stance.amount();
		arm.y = Mth.lerp(amount, arm.y, stance.neckY() + 2 * Mth.cos(stance.body()));
		arm.z = Mth.lerp(amount, arm.z, 2 * Mth.sin(stance.body()));
		if (!busy) {
			arm.xRot = Mth.lerp(amount, arm.xRot, pole ? stance.poleArmX() : stance.armX());
			arm.yRot = Mth.lerp(amount, arm.yRot, 0);
			arm.zRot = Mth.lerp(amount, arm.zRot, side * (pole ? stance.poleArmZ() : stance.armZ()));
		}
	}
}
