package dev.ski.mixin.client;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import dev.ski.client.camera.RiderCamera;
import dev.ski.client.config.ClientConfig;
import dev.ski.client.render.RiderPose;
import dev.ski.rider.RiderState;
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
 * block, sinks into the stance and on landing, leans into turns with the body, shakes with the snow, and is
 * drawn down where a long fall is taking it.
 *
 * <p>All of it is done to the camera itself, so that whatever draws with it, shaders included, sees the same.
 */
@Mixin(Camera.class)
public abstract class CameraMixin implements RiderCamera {
	/** How much of the body's lean into a turn the view takes on. All of it is more than a stomach likes. */
	@Unique
	private static final float ROLL = 0.4F;
	/** How far the view sinks in the stance and in a tuck, and how far the snow shakes it. */
	@Unique
	private static final double STANCE = 0.12, TUCK = 0.3, CHATTER = 0.012;
	/** The eye is not brought closer to the feet than this, nor closer to a block than {@link #MARGIN}. */
	@Unique
	private static final double KNEES = 0.8, MARGIN = 0.25;
	/** How far the head is nodded for each block that a hard landing takes the eyes down, in radians. */
	@Unique
	private static final float SLAM_NOD = 0.3F;
	/** The steepest fall that the eyes are drawn to, in degrees below level: past it they are drawn no further. */
	@Unique
	private static final float DIVE_MOST = 60;
	/** How far the view is rolled, in degrees, at the most that a landing that was not clean rocks the skier. */
	@Unique
	private static final float WOBBLE = 9;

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
		RiderState state = RiderState.of(player);
		float amount = state.shown.amount(partialTick);
		if (amount <= 0) {
			return;
		}
		double lift = state.shown.lift(player, partialTick);
		if (detached || player.isSleeping()) {
			// Seen from outside, the camera only has to stay with the model.
			ski$shift(new Vec3(0, lift, 0));
			return;
		}

		float roll = state.shown.roll(partialTick), air = state.shown.air(partialTick), compress = state.shown.compress(partialTick), slam = state.shown.slam(partialTick);
		float crash = state.shown.crash(partialTick), getup = state.shown.getup(partialTick);
		float crashMix = Mth.clamp(Math.max(crash, getup), 0F, 1F);
		// Two waves that never quite repeat, at a pace set by the distance covered.
		double phase = state.shown.phase(partialTick);
		float shake = (float) (Math.sin(phase) * 0.6 + Math.sin(phase * 1.73 + 1.3) * 0.4) * amount * Math.min(1, state.shown.rush(partialTick) / 0.5F) * (1 - air);

		// Of what the body does of its own weight the eyes have only what the legs give under them: the rest is for whoever looks on.
		double down = amount * STANCE * (1 - 0.5 * air) + state.shown.tuck(partialTick) * (player.isCrouching() ? 0.05 : TUCK) + compress + slam
				+ ClientConfig.body / 100F * state.shown.body().load(partialTick) - shake * CHATTER + state.shown.crashDip(partialTick) * amount;
		double kneeFloor = Mth.lerp(crashMix, KNEES, 0.55);
		down = Math.min(down, Math.max(0, player.getEyeHeight() - kneeFloor));
		double side = Math.sin(roll * Mth.DEG_TO_RAD) * RiderPose.SWAY, ahead = Math.sin(state.shown.lean(partialTick) * Mth.DEG_TO_RAD) * RiderPose.REACH;
		float yaw = Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot) * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);
		ski$shift(new Vec3(headX * ahead - headZ * side, lift - down, headZ * ahead + headX * side));

		// Leaning right turns the view clockwise, for one who looks the way they go; landing nods the head, and a
		// hard one nods it hard. Coming down, the eyes go some of the way to where the fall is taking them.
		// One that was not clean rocks it from side to side, for as long as the skier takes to have their skis again.
		// During a crash, keep first-person camera tilt bounded and upright rather than spinning 360 degrees.
		rotation.rotateZ(-(roll * ROLL * state.lookAlong(player, partialTick) + shake * 0.25F
				+ (state.shown.wobble(partialTick) * WOBBLE + state.shown.crashRoll(partialTick)) * amount) * Mth.DEG_TO_RAD);
		rotation.rotateX(-compress * 0.15F - slam * SLAM_NOD
				- (Math.min(state.shown.dive(partialTick), DIVE_MOST) * ClientConfig.fallLook / 100F + state.shown.crashPitch(partialTick) * amount) * Mth.DEG_TO_RAD);
		// The same world attitude as the model, about the same point of it; the optional level view takes only horizontal radio yaw.
		Quaternionf over = state.viewRotation(partialTick, ClientConfig.level);
		if (crashMix > 0F) {
			over = new Quaternionf(over).slerp(new Quaternionf(), Mth.clamp(crashMix * 1.4F, 0F, 1F)).normalize();
		}
		Vector3f middle = RiderPose.pivot(player, partialTick).rotateY(Mth.PI - yaw);
		Vector3f arm = new Vector3f((float) (position.x - Mth.lerp(partialTick, player.xo, player.getX())),
				(float) (position.y - Mth.lerp(partialTick, player.yo, player.getY()) - lift),
				(float) (position.z - Mth.lerp(partialTick, player.zo, player.getZ()))).sub(middle);
		Vector3f round = over.transform(new Vector3f(arm)).sub(arm);
		ski$shift(new Vec3(round.x, round.y, round.z));
		rotation.premul(over);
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
