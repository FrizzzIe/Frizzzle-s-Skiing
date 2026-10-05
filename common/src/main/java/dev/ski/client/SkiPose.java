package dev.ski.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.ski.SkiState;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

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

	/** How far the head of the view moves into a turn and out over the skis, in blocks at a right angle of lean. */
	public static final double SWAY = 0.25, REACH = 0.3;
	/** How far above the feet a skier's neck is, in blocks. */
	private static final double NECK = 1.3;

	public static SkiPose of(Player player, float partialTick) {
		SkiState state = SkiState.of(player);
		float amount = state.amount(partialTick);
		float tuck = state.tuck(partialTick), air = state.air(partialTick), brake = state.brake(partialTick);
		float knee = amount * Mth.clamp(0.5F + 0.4F * tuck - 0.1F * air + state.compress(partialTick) * 2, 0.2F, 1.1F);
		float body = knee * 1.1F;
		// The legs are as long as ever, so the hips come down as the feet go forward.
		float hipY = 2 * LEG - LEG * Mth.cos(knee) - HALF_FOOT * Mth.sin(knee);
		float hipZ = LEG * Mth.sin(body);
		float neckY = hipY - LEG * Mth.cos(body);
		float skiPitch = (state.pitch(partialTick) * amount - lean(player, partialTick)) * Mth.DEG_TO_RAD;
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
	public static void lean(PoseStack pose, Player player, float partialTick) {
		SkiState state = SkiState.of(player);
		float flip = state.flip(partialTick);
		if (flip != 0) {
			pose.translate(0, MIDDLE, 0);
			pose.mulPose(Axis.XP.rotationDegrees(-flip));
			pose.translate(0, -MIDDLE, 0);
		}
		pose.mulPose(Axis.ZP.rotationDegrees(-roll(player, partialTick)));
		pose.mulPose(Axis.XP.rotationDegrees(-lean(player, partialTick)));
	}

	/** How far a player is drawn leaning into the turn, in degrees. */
	public static float roll(Player player, float partialTick) {
		float roll = SkiState.of(player).roll(partialTick);
		return ownView(player) ? under(roll, SWAY) : roll;
	}

	/** How far a player is drawn leaning down the hill, in degrees. */
	public static float lean(Player player, float partialTick) {
		float lean = SkiState.of(player).lean(partialTick);
		return ownView(player) ? under(lean, REACH) : lean;
	}

	/**
	 * Whether a player is drawn for the view from their own eyes, as some mods do and as shadows want. The view
	 * goes only a little of the way that a leaning head does, and a body that went all of it would be lying
	 * in front of the eyes. So it leans as far as keeps its neck under them.
	 */
	private static boolean ownView(Player player) {
		Minecraft minecraft = Minecraft.getInstance();
		return player == minecraft.getCameraEntity() && !minecraft.gameRenderer.getMainCamera().isDetached();
	}

	/** The lean that takes the neck as far as the view goes for a lean, in degrees. */
	private static float under(float degrees, double reach) {
		return (float) Math.asin(Mth.sin(degrees * Mth.DEG_TO_RAD) * reach / NECK) * Mth.RAD_TO_DEG;
	}
}
