package dev.ski.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.ski.SkiState;
import net.minecraft.util.Mth;

/**
 * How a skier stands, in the units and axes of the player model: sixteen to a block, y downward, front
 * towards negative z.
 *
 * <p>The model's legs do not bend, so the stance is that of someone sitting back on a chair that is not
 * there: feet forward of the hips, body forward over them.
 *
 * @param amount   how much of the stance is taken up, from 0 to 1
 * @param knee     how far the legs are swung forward from the hips, in radians
 * @param body     how far the body leans forward from the neck down, in radians
 * @param neckY    where the top of the body is
 * @param hipY     where the legs begin
 * @param hipZ     how far back they begin
 * @param spread   how far the right leg is swung outward, in radians
 * @param toeIn    how far each ski is turned inward, in radians
 * @param skiPitch how far the tips of the skis point down against the body's own lean, in radians
 * @param armX     how far the arms are swung, forward if negative
 * @param armZ     how far the right arm is swung outward
 */
public record SkiPose(float amount, float knee, float body, float neckY, float hipY, float hipZ, float spread, float toeIn, float skiPitch, float armX,
		float armZ) {
	/** Half the depth of a leg: how far its front edge dips when it swings forward. */
	public static final float HALF_FOOT = 2;
	public static final float LEG = 12;
	/** Where the right leg begins, to the side. */
	public static final float HIP_X = -1.9F;

	public static SkiPose of(SkiState state, float partialTick) {
		float amount = state.amount(partialTick);
		float tuck = state.tuck(partialTick), air = state.air(partialTick), brake = state.brake(partialTick);
		float knee = amount * Mth.clamp(0.5F + 0.4F * tuck - 0.1F * air + state.compress(partialTick) * 2, 0.2F, 1.1F);
		float body = knee * 1.1F;
		// The legs are as long as ever, so the hips come down as the feet go forward.
		float hipY = 2 * LEG - LEG * Mth.cos(knee) - HALF_FOOT * Mth.sin(knee);
		float hipZ = LEG * Mth.sin(body);
		float neckY = hipY - LEG * Mth.cos(body);
		float skiPitch = (state.pitch(partialTick) * amount - state.lean(partialTick)) * Mth.DEG_TO_RAD;
		float armX = Mth.lerp(air, Mth.lerp(tuck, -0.75F, -1.5F), -0.9F);
		float armZ = Mth.lerp(air, Mth.lerp(tuck, 0.3F, -0.15F), 0.9F) + 0.15F * brake;
		return new SkiPose(amount, knee, body, neckY, hipY, hipZ, amount * (0.05F + 0.15F * brake), 0.22F * brake, skiPitch, armX, armZ);
	}

	/** How far above the feet the point is that a skier turns over about, in blocks. */
	public static final float MIDDLE = 0.9F;

	/**
	 * Leans a player about their feet: into the turn, and down the hill. One turning over in the air does that
	 * about their middle. To be done before the model is flipped.
	 */
	public static void lean(PoseStack pose, SkiState state, float partialTick) {
		float flip = state.flip(partialTick);
		if (flip != 0) {
			pose.translate(0, MIDDLE, 0);
			pose.mulPose(Axis.XP.rotationDegrees(-flip));
			pose.translate(0, -MIDDLE, 0);
		}
		pose.mulPose(Axis.ZP.rotationDegrees(-state.roll(partialTick)));
		pose.mulPose(Axis.XP.rotationDegrees(-state.lean(partialTick)));
	}
}
