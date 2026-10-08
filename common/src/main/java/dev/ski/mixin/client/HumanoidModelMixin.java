package dev.ski.mixin.client;

import org.joml.Vector3f;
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
	/** Whether the body and head were last put where nothing but this puts them, and so are there still. */
	@Unique
	private boolean ski$leant;

	@Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
	private void ski$stand(T entity, float limbSwing, float limbSwingAmount, float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {
		if (ski$leant) {
			// The game sets most of a model anew for whoever is drawn with it next, but not these.
			body.x = body.zRot = head.x = head.zRot = 0;
			hat.copyFrom(head);
			ski$leant = false;
		}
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

		// The body bends from the hips, forward and to the side, and is turned on them: the neck goes where that takes it.
		body.xRot = Mth.lerp(amount, body.xRot, stance.bodyX());
		body.yRot += stance.bodyY();
		body.zRot = stance.bodyZ();
		body.x = head.x = stance.neckX();
		body.y = Mth.lerp(amount, body.y, stance.neckY());
		head.y = Mth.lerp(amount, head.y, stance.neckY());
		// The eyes stay on where the skier is going, whichever way the body under them leans and points.
		head.xRot = Mth.clamp(head.xRot - SkiPose.lean(player, partialTick) * Mth.DEG_TO_RAD + stance.headX(), -1.5F, 1.5F);
		head.yRot = Mth.lerp(amount, head.yRot, Mth.clamp(head.yRot + stance.headY(), -1.3F, 1.3F));
		head.zRot = stance.headZ();
		hat.copyFrom(head);
		ski$leant = true;

		ski$leg(rightLeg, stance, 1, stance.hipRight(), stance.kneeRight());
		ski$leg(leftLeg, stance, -1, stance.hipLeft(), stance.kneeLeft());
		boolean busy = attackTime > 0 || player.isUsingItem();
		boolean right = player.getMainArm() == HumanoidArm.RIGHT;
		ski$arm(rightArm, stance, 1, busy || rightArmPose != HumanoidModel.ArmPose.EMPTY && rightArmPose != HumanoidModel.ArmPose.ITEM,
				SkiState.pole(player, right ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND));
		ski$arm(leftArm, stance, -1, busy || leftArmPose != HumanoidModel.ArmPose.EMPTY && leftArmPose != HumanoidModel.ArmPose.ITEM,
				SkiState.pole(player, right ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND));
	}

	@Unique
	private static void ski$leg(ModelPart leg, SkiPose stance, int side, float hip, float knee) {
		float amount = stance.amount();
		leg.y = Mth.lerp(amount, leg.y, hip);
		leg.z = Mth.lerp(amount, leg.z, stance.hipZ());
		leg.xRot = Mth.lerp(amount, leg.xRot, -knee);
		leg.yRot = Mth.lerp(amount, leg.yRot, 0);
		leg.zRot = Mth.lerp(amount, leg.zRot, side * stance.spread());
	}

	/**
	 * Arms go with the shoulders, and are held as on poles unless they are busy with something. One with a
	 * pole in its hand works it; one with something else in it only does as if. They hang from the body as it
	 * is bent and turned, so that the one on the inside of a turn is the higher.
	 */
	@Unique
	private static void ski$arm(ModelPart arm, SkiPose stance, int side, boolean busy, boolean pole) {
		float amount = stance.amount();
		Vector3f shoulder = stance.shoulder(side);
		arm.x = Mth.lerp(amount, arm.x, shoulder.x);
		arm.y = Mth.lerp(amount, arm.y, shoulder.y);
		arm.z = Mth.lerp(amount, arm.z, shoulder.z);
		if (!busy) {
			arm.xRot = Mth.lerp(amount, arm.xRot, (pole ? stance.poleArmX() : stance.armX()) + side * stance.armSwing());
			arm.yRot = Mth.lerp(amount, arm.yRot, stance.bodyY());
			arm.zRot = Mth.lerp(amount, arm.zRot, side * (pole ? stance.poleArmZ() : stance.armZ()) + stance.bodyZ());
		}
	}
}
