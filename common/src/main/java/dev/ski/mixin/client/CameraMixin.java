package dev.ski.mixin.client;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import dev.ski.SkiState;
import dev.ski.client.SkiCamera;
import dev.ski.client.SkiConfig;
import dev.ski.client.SkiPose;
import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The skier's view: the head rides at the height of the smoothed ground rather than hopping from block to
 * block, sinks into the stance and on landing, leans into turns with the body, and shakes with the snow.
 *
 * <p>All of it is done to the camera itself, so that whatever draws with it, shaders included, sees the same.
 */
@Mixin(Camera.class)
public abstract class CameraMixin implements SkiCamera {
	/** How much of the body's lean into a turn the view takes on. All of it is more than a stomach likes. */
	@Unique
	private static final float ROLL = 0.4F;
	/** How far the view sinks in the stance and in a tuck, and how far the snow shakes it. */
	@Unique
	private static final double STANCE = 0.12, TUCK = 0.3, CHATTER = 0.012;
	/** The eye is not brought closer to the feet than this, nor closer to a block than {@link #MARGIN}. */
	@Unique
	private static final double KNEES = 0.8, MARGIN = 0.25;

	@Shadow
	private BlockGetter level;
	@Shadow
	private Entity entity;
	@Shadow
	private Vec3 position;
	@Shadow
	private boolean detached;
	@Shadow
	@Final
	private Quaternionf rotation;
	@Shadow
	@Final
	private Vector3f forwards;
	@Shadow
	@Final
	private Vector3f up;
	@Shadow
	@Final
	private Vector3f left;

	@Shadow
	protected abstract void setPosition(Vec3 pos);

	@Override
	public void ski$apply(float partialTick) {
		if (!(entity instanceof Player player) || level == null) {
			return;
		}
		SkiState state = SkiState.of(player);
		float amount = state.amount(partialTick);
		if (amount <= 0) {
			return;
		}
		double lift = state.lift(player, partialTick);
		if (detached || player.isSleeping()) {
			// Seen from outside, the camera only has to stay with the model.
			ski$shift(new Vec3(0, lift, 0));
			return;
		}

		float roll = state.roll(partialTick), air = state.air(partialTick), compress = state.compress(partialTick);
		// Two waves that never quite repeat, at a pace set by the distance covered.
		double phase = state.phase(partialTick);
		float shake = (float) (Math.sin(phase) * 0.6 + Math.sin(phase * 1.73 + 1.3) * 0.4) * amount * Math.min(1, state.rush(partialTick) / 0.5F) * (1 - air);

		double down = amount * STANCE * (1 - 0.5 * air) + state.tuck(partialTick) * (player.isCrouching() ? 0.05 : TUCK) + compress - shake * CHATTER;
		down = Math.min(down, Math.max(0, player.getEyeHeight() - KNEES));
		double side = Math.sin(roll * Mth.DEG_TO_RAD) * SkiPose.SWAY, ahead = Math.sin(state.lean(partialTick) * Mth.DEG_TO_RAD) * SkiPose.REACH;
		float yaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot) * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);
		ski$shift(new Vec3(headX * ahead - headZ * side, lift - down, headZ * ahead + headX * side));

		// Leaning right turns the view clockwise; landing nods the head.
		rotation.rotateZ(-(roll * ROLL + shake * 0.25F) * Mth.DEG_TO_RAD);
		rotation.rotateX(-compress * 0.15F);
		float flip = state.flip(partialTick), wheel = state.wheel(partialTick);
		if ((flip != 0 || wheel != 0) && !SkiConfig.level) {
			// Turning over: the head goes round the middle of the body, and looks where that points it. Forwards,
			// and then sideways about the way that leaves the body facing.
			Quaternionf over = new Quaternionf().rotationAxis(flip * Mth.DEG_TO_RAD, (float) headZ, 0, (float) -headX)
					.rotateAxis(wheel * Mth.DEG_TO_RAD, (float) headX, 0, (float) headZ);
			Vector3f arm = new Vector3f((float) (position.x - Mth.lerp(partialTick, player.xo, player.getX())),
					(float) (position.y - Mth.lerp(partialTick, player.yo, player.getY()) - lift - SkiPose.MIDDLE),
					(float) (position.z - Mth.lerp(partialTick, player.zo, player.getZ())));
			Vector3f round = over.transform(new Vector3f(arm)).sub(arm);
			ski$shift(new Vec3(round.x, round.y, round.z));
			rotation.premul(over);
		}
		forwards.set(0, 0, -1).rotate(rotation);
		up.set(0, 1, 0).rotate(rotation);
		left.set(-1, 0, 0).rotate(rotation);
	}

	/** Moves the camera, but not into a block. */
	@Unique
	private void ski$shift(Vec3 by) {
		double length = by.length();
		if (length < 1.0E-4) {
			return;
		}
		Vec3 to = position.add(by);
		HitResult hit = level.clip(new ClipContext(position, to.add(by.scale(MARGIN / length)), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, entity));
		if (hit.getType() != HitResult.Type.MISS) {
			to = position.add(by.scale(Math.max(0, hit.getLocation().distanceTo(position) - MARGIN) / length));
		}
		setPosition(to);
	}
}
