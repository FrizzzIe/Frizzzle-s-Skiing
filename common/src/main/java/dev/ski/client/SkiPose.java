package dev.ski.client;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.ski.SkiState;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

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
 * @param poleArmX how far an arm with a pole in its hand is swung
 * @param poleArmZ how far the right arm is swung outward with a pole in its hand
 * @param poleX    how far the tips of the poles are swung back from straight below the hands
 * @param poleZ    how far the tip of the right pole is swung outward
 */
public record SkiPose(float amount, float knee, float body, float neckY, float hipY, float hipZ, float spread, float toeIn, float skiPitch, float armX,
		float armZ, float poleArmX, float poleArmZ, float poleX, float poleZ) {
	/** Half the depth of a leg: how far its front edge dips when it swings forward. */
	public static final float HALF_FOOT = 2;
	public static final float LEG = 12;
	/** Where the right leg begins, to the side. */
	public static final float HIP_X = -1.9F;

	/** How far the head of the view moves into a turn and out over the skis, in blocks at a right angle of lean. */
	public static final double SWAY = 0.25, REACH = 0.3;
	/** How far above the feet a skier's neck is, in blocks. */
	private static final double NECK = 1.3;

	/** How far down an arm the hand holds a pole, and how long the pole is from there to its tip. */
	public static final float HAND = 9, POLE = 23;
	/**
	 * How far the arms are swung when the poles go in, and at the end of the swing back that follows the push,
	 * from straight down at the ground.
	 */
	private static final float FRONT = -1.6F, BACK = 0.5F;
	/** How far above the ground the tips are carried at the least, and how much more than that half way through swinging them forward. */
	private static final float CLEAR = 2, SWUNG = 3;

	public static SkiPose of(Player player, float partialTick) {
		SkiState state = SkiState.of(player);
		float amount = state.amount(partialTick);
		float tuck = state.tuck(partialTick), air = state.air(partialTick), brake = state.brake(partialTick), slide = state.slide(partialTick);
		// A stroke of the poles is made with the whole body, which comes down on them and is straightened in the swing forward.
		float drive = amount * state.drive(partialTick), stroke = state.stroke(partialTick);
		float push = stroke >= 1 && stroke < 2 ? stroke - 1 : -1, swing = stroke >= 2 ? (stroke - 2) / 2 : (stroke + 1) / 2;
		float crunch = drive * (push >= 0 ? smooth(push) : 1 - smooth(Math.min(1, swing * 2)));
		// Sliding sideways, a skier sits down to it, with the feet apart and the arms out to stay over them.
		float knee = amount * Mth.clamp(0.5F + 0.4F * tuck - 0.1F * air + state.compress(partialTick) * 2 + 0.06F * crunch + 0.2F * slide, 0.2F, 1.1F);
		float body = knee * 1.1F + 0.3F * crunch;
		// The legs are as long as ever, so the hips come down as the feet go forward.
		float hipY = 2 * LEG - LEG * Mth.cos(knee) - HALF_FOOT * Mth.sin(knee);
		float hipZ = LEG * Mth.sin(body);
		float neckY = hipY - LEG * Mth.cos(body);
		float skiPitch = (state.pitch(partialTick) * amount - lean(player, partialTick)) * Mth.DEG_TO_RAD;
		float armX = Mth.lerp(air, Mth.lerp(tuck, -0.75F, -1.5F), -0.9F);
		float armZ = Mth.lerp(air, Mth.lerp(tuck, 0.3F, -0.15F), 0.9F) + 0.15F * brake + 0.45F * slide;

		// The poles are a matter of where the ground is, so they are worked out as seen from the skis, which lie on
		// it: how high above it the shoulders are, and how far behind the feet.
		float cos = Mth.cos(skiPitch), sin = Mth.sin(skiPitch);
		float below = neckY + 2 * Mth.cos(body) - 2 * LEG - 1, behind = 2 * Mth.sin(body) - hipZ + LEG * Mth.sin(knee);
		float high = -(below * cos + behind * sin), back = behind * cos - below * sin;
		// Held with the tips trailing behind, and tucked under the arms in a tuck.
		float poleArmX = armX, poleArmZ = armZ;
		float poleX = Math.max(Mth.lerp(air, Mth.lerp(tuck, 1.15F, 1.3F), 0.9F), tip(high - HAND * Mth.cos(armX - skiPitch) - CLEAR + 40 * air));
		float poleZ = Mth.lerp(air, Mth.lerp(tuck, 0.12F, 0), 0.45F) + 0.1F * brake + 0.2F * slide;
		if (drive > 0) {
			// In by the feet with the hands out in front, and from there the tips stay where they are while the
			// skier slides past them: the arms come down and back as far as that takes, then let go and swing on.
			float reach = (float) SkiState.POLE_REACH * 16 / 0.9375F;
			float plant = planted(high, back, FRONT), let = arm(high, back, plant + reach);
			float arm, clear = 0;
			if (push >= 0) {
				arm = arm(high, back, plant + push * reach);
			} else {
				arm = swing < 0.2F ? Mth.lerp(smooth(swing / 0.2F), let, BACK) : Mth.lerp(smooth((swing - 0.2F) / 0.8F), BACK, FRONT);
				clear = SWUNG * (1 - (2 * swing - 1) * (2 * swing - 1));
			}
			poleArmX = Mth.lerp(drive, armX, arm + skiPitch);
			poleArmZ = Mth.lerp(drive, armZ, 0.1F);
			poleX = Mth.lerp(drive, poleX, tip(high - HAND * Mth.cos(arm) - clear));
			poleZ = Mth.lerp(drive, poleZ, 0.04F);
		}
		return new SkiPose(amount, knee, body, neckY, hipY, hipZ, amount * (0.05F + 0.15F * brake + 0.08F * slide), 0.22F * brake, skiPitch, armX, armZ, poleArmX, poleArmZ,
				poleX + skiPitch, poleZ);
	}

	private static float smooth(float share) {
		return share * share * (3 - 2 * share);
	}

	/** How far back from straight below the hand the tip of a pole is swung to be on the ground, for a hand this high above it. */
	private static float tip(float height) {
		return (float) Math.acos(Mth.clamp(height / POLE, -1, 1));
	}

	/** How far behind the feet a pole is in the ground, for shoulders so high and so far back and arms swung so far. */
	private static float planted(float high, float back, float arm) {
		float hand = high - HAND * Mth.cos(arm);
		return back + HAND * Mth.sin(arm) + Mth.sqrt(Math.max(0, POLE * POLE - hand * hand));
	}

	/** How far the arms are swung to have the poles in the ground a given way behind the feet: the further back, the further. */
	private static float arm(float high, float back, float behind) {
		float from = FRONT, to = BACK;
		for (int i = 0; i < 12; i++) {
			float middle = (from + to) / 2;
			if (planted(high, back, middle) < behind) {
				from = middle;
			} else {
				to = middle;
			}
		}
		return (from + to) / 2;
	}

	/** How far above the feet the point is that a skier turns over about, in blocks. */
	public static final float MIDDLE = 0.9F;

	/**
	 * Leans a player about their feet: into the turn, and down the hill. One turning over in the air does that
	 * about their middle. To be done before the model is flipped.
	 */
	public static void lean(PoseStack pose, Player player, float partialTick) {
		lean(pose, player, partialTick, new Vector3f(0, MIDDLE, 0));
	}

	/** @param middle where the middle of the player is, from where they are being drawn */
	public static void lean(PoseStack pose, Player player, float partialTick, Vector3f middle) {
		SkiState state = SkiState.of(player);
		float flip = state.flip(partialTick), wheel = state.wheel(partialTick);
		if (flip != 0 || wheel != 0) {
			// Over forwards, and then over sideways about the way that leaves them facing.
			pose.translate(middle.x, middle.y, middle.z);
			pose.mulPose(Axis.XP.rotationDegrees(-flip));
			pose.mulPose(Axis.ZP.rotationDegrees(-wheel));
			pose.translate(-middle.x, -middle.y, -middle.z);
		}
		pose.mulPose(Axis.ZP.rotationDegrees(-roll(player, partialTick)));
		pose.mulPose(Axis.XP.rotationDegrees(-lean(player, partialTick)));
	}

	/**
	 * Where the middle of a player is, from where they are being drawn, which is not always where they are: a
	 * mod that draws the body for the view from its own eyes draws it a little way behind them, to be out of
	 * their way. The view turns over about the middle of the player, and a body that turned over about its own
	 * would come round to in front of the eyes, and through them.
	 *
	 * @param pose     what the player is drawn with, turned to face as they do and no more than that
	 * @param yBodyRot how far that is
	 */
	public static Vector3f middle(PoseStack pose, Player player, float partialTick, float yBodyRot) {
		Vector3f middle = new Vector3f(0, MIDDLE, 0);
		SkiState state = SkiState.of(player);
		if (state.flip(partialTick) == 0 && state.wheel(partialTick) == 0 || !ownView(player)) {
			return middle;
		}
		float facing = (180 - yBodyRot) * Mth.DEG_TO_RAD, scale = player.getScale();
		Matrix4f drawn = new Matrix4f(pose.last().pose()).rotateY(-facing);
		// Drawn with something else than the view of the eyes, the light's for one, there is no telling from this where.
		if (Math.abs(drawn.m00() + drawn.m11() + drawn.m22() - 3 * scale) > 1.0E-3F) {
			return middle;
		}
		Vec3 eye = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
		Vector3f found = new Vector3f((float) (Mth.lerp(partialTick, player.xo, player.getX()) - eye.x) - drawn.m30(),
				(float) (Mth.lerp(partialTick, player.yo, player.getY()) + state.lift(player, partialTick) + MIDDLE - eye.y) - drawn.m31(),
				(float) (Mth.lerp(partialTick, player.zo, player.getZ()) - eye.z) - drawn.m32()).rotateY(-facing).div(scale);
		return found.distance(middle) < 1 ? found : middle;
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
