package dev.ski.client.render;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.ski.client.config.ClientConfig;
import dev.ski.rider.Attitude;
import dev.ski.rider.Body;
import dev.ski.rider.Gear;
import dev.ski.rider.Grab;
import dev.ski.rider.RiderState;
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
 * <p>Over that, the body does what {@link Body} has it do of its own weight, as far as {@link ClientConfig#body}
 * will have it: with that at nothing, it is held as stiff as the legs put it.
 *
 * @param amount    how much of the stance is taken up, from 0 to 1
 * @param knee      how far the legs are swung forward from the hips, in radians: the one that is swung the less
 * @param kneeRight how far the right leg is: the leg on the inside of a turn is the shorter for it, the snow being nearer to its hip
 * @param kneeLeft  how far the left leg is
 * @param body      how far the body leans forward from the neck down, in radians
 * @param bodyX     how far the body is turned about each of the model's axes, to lean so and to the side and to be turned from the skis
 * @param bodyY     as {@code bodyX}
 * @param bodyZ     as {@code bodyX}
 * @param neckX     how far to the side the top of the body is, which bends over from the hips
 * @param neckY     where the top of the body is
 * @param hipY      where the legs begin, between the two of them
 * @param hipRight  where the right leg begins: the hips are tipped as the body over them is
 * @param hipLeft   where the left leg begins
 * @param hipZ      how far back they begin
 * @param spread    how far the right leg is swung outward, in radians
 * @param toeIn     how far each ski is turned inward, in radians
 * @param skiPitch  how far the tips of the skis point down against the body's own lean, in radians: of a board, the end that is to its rider's left foot
 * @param headX     how far the head is nodded on top of where it looks, in radians, chin down if positive
 * @param headY     how far it is turned on top of that, to the right if positive
 * @param headZ     how far it is tipped to the side, to the left if positive: nearer to level than the body is
 * @param armX      how far the arms are swung, forward if negative
 * @param armZ      how far the right arm is swung outward
 * @param poleArmX  how far an arm with a pole in its hand is swung
 * @param poleArmZ  how far the right arm is swung outward with a pole in its hand
 * @param armSwing  how far the right arm is swung back on top of that, and the left arm forward
 * @param poleX     how far the tips of the poles are swung back from straight below the hands
 * @param poleZ     how far the tip of the right pole is swung outward
 * @param grip      how far the arm that grabs has gone to where the grab has it, from 0 to 1
 * @param grabHand  which arm that is: the right if 1, the left if -1
 * @param grabX     how far that arm is swung for the grab, as {@code armX}
 * @param grabZ     how far it is swung outward for it, as {@code armZ} is of the right arm
 */
public record RiderPose(float amount, float knee, float kneeRight, float kneeLeft, float body, float bodyX, float bodyY, float bodyZ, float neckX, float neckY,
		float hipY, float hipRight, float hipLeft, float hipZ, float spread, float toeIn, float skiPitch, float headX, float headY, float headZ, float armX,
		float armZ, float poleArmX, float poleArmZ, float armSwing, float poleX, float poleZ, float grip, int grabHand, float grabX, float grabZ) {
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

	/** How far a leg on the inside of a turn may be swung forward to be short enough, in radians. */
	private static final float INSIDE = 1.45F;
	/** How much further apart the legs are swung in a lean of {@link #EDGED} degrees, in radians. */
	private static final float APART = 0.05F, EDGED = 40;
	/** How much of the lean that a skier has into a turn their head does not take. */
	private static final float LEVEL = 0.6F;
	/**
	 * How far a skier who is thrown all the way into turning over off a jump is bent forward for it, and to the
	 * side, and turned from their skis, in radians; and how far their arms are then swung down and back, or up
	 * if it is backwards that they go, and outward, and round.
	 */
	private static final float THROWN_OVER = 0.3F, THROWN_SIDE = 0.35F, THROWN_ROUND = 0.6F;
	private static final float ARMS_DOWN = 1, ARMS_UP = 1.5F, ARMS_OUT = 0.3F, ARMS_ROUND = 0.8F;
	/**
	 * A skier on water sits back over the tails of the skis: how much further the legs are bent for it, how far
	 * the body is taken up out of its bend forward, in radians, and how far the arms are put out and brought
	 * forward to stay over the skis so.
	 */
	private static final float SKIM_SAT = 0.14F, SKIM_UPRIGHT = 0.22F, SKIM_ARMS_OUT = 0.3F, SKIM_ARMS_ON = 0.25F;
	/**
	 * On a board a rider stands across it, their left foot to its nose and their chest to its right: the whole of
	 * them is turned so far from where it points, in radians, and from the hips up they are turned
	 * {@link #OPEN} of the way back, the head doing the rest of looking where they go. Their feet are apart by
	 * legs swung out {@link #ASTRIDE}, and they stand {@link #UPRIGHT} as far down as on skis, not sitting back
	 * over nothing but with the board under all of them. Riding it switch they stand on it as ever, and it is
	 * the board that goes the other way: their chest is to the left of that, and all else follows from it.
	 */
	public static final float SIDEWAYS = Mth.HALF_PI;
	private static final float OPEN = 0.35F, ASTRIDE = 0.25F, UPRIGHT = 0.6F;
	/**
	 * A board is turned on one edge or the other, and its rider does not stand to both alike. On the one under
	 * their heels they sit back over it as on a chair, bent forward over the knees to stay there, with the hands
	 * out in front: how much further the legs are bent for that when all of {@link #EDGED} is leant, and how far
	 * the arms are brought forward. On the one under their toes they are leant out over it with the legs nearly
	 * straight under them and the body taken up out of its bend: by how much less the legs are bent, and how
	 * far the body is taken up, in radians.
	 */
	private static final float HEEL_SAT = 0.35F, HEEL_ARMS = 0.5F, TOE_STRAIGHT = 0.2F, TOE_UP = 0.4F;
	/**
	 * With a hand on the skis, the legs are drawn up to it as far as a tuck takes them and this much more, and
	 * the body is bent down to them this much further, in radians.
	 */
	private static final float GRAB_DRAWN = 0.45F, GRAB_BENT = 0.25F;
	/**
	 * Rocked by a landing that was not clean, the body is tipped this far to the side at the most, in radians,
	 * and the arms put out this much further to stay over the skis.
	 */
	private static final float WOBBLE_TILT = 0.3F, WOBBLE_ARMS = 0.6F;

	/** A skier with no hand on their skis. */
	public RiderPose(float amount, float knee, float kneeRight, float kneeLeft, float body, float bodyX, float bodyY, float bodyZ, float neckX, float neckY,
			float hipY, float hipRight, float hipLeft, float hipZ, float spread, float toeIn, float skiPitch, float headX, float headY, float headZ, float armX,
			float armZ, float poleArmX, float poleArmZ, float armSwing, float poleX, float poleZ) {
		this(amount, knee, kneeRight, kneeLeft, body, bodyX, bodyY, bodyZ, neckX, neckY, hipY, hipRight, hipLeft, hipZ, spread, toeIn, skiPitch, headX, headY, headZ,
				armX, armZ, poleArmX, poleArmZ, armSwing, poleX, poleZ, 0, 1, 0, 0);
	}

	/** How much of a skier's weight is in the head, in the body, in both arms and in both legs. */
	private static final float HEAD = 0.08F, BODY = 0.5F, ARMS = 0.1F, LEGS = 0.32F;

	public static RiderPose of(Player player, float partialTick) {
		RiderState state = RiderState.of(player);
		Body weight = state.shown.body();
		boolean board = state.gear == Gear.BOARD;
		int chest = state.chest;
		float amount = state.shown.amount(partialTick);
		// How much the body does of its own weight, and how far it goes of what it can only do or not.
		float motion = amount * ClientConfig.body / 100F, share = Math.min(1, motion);
		float tuck = state.shown.tuck(partialTick), air = state.shown.air(partialTick), brake = state.shown.brake(partialTick), slide = state.shown.slide(partialTick);
		float skim = amount * state.shown.skim(partialTick);
		// A stroke of the poles is made with the whole body, which comes down on them and is straightened in the swing forward.
		float drive = amount * state.drive(partialTick), stroke = state.stroke(partialTick);
		float push = stroke >= 1 && stroke < 2 ? stroke - 1 : -1, swing = stroke >= 2 ? (stroke - 2) / 2 : (stroke + 1) / 2;
		float crunch = drive * (push >= 0 ? smooth(push) : 1 - smooth(Math.min(1, swing * 2)));
		// Sliding sideways, a skier sits down to it, with the feet apart and the arms out to stay over them.
		// The weight of a turn bends the legs. In the air they are drawn up, the more for turning over, and put out again to meet the ground.
		float stow = share * weight.stow(partialTick), pull = share * weight.pull(partialTick);
		float roll = roll(player, partialTick), planted = share * (1 - air);
		Grab grab = state.shown.gripped();
		float grip = grab == null ? 0 : amount * state.shown.grip(partialTick), wobble = amount * state.shown.wobble(partialTick);
		float crash = amount * state.shown.crash(partialTick), getup = amount * state.shown.getup(partialTick);
		float edge = board ? edge(chest * roll, planted) : 0, heel = Math.max(0, -edge), toe = Math.max(0, edge);
		float stood = 0.5F + 0.4F * tuck - 0.1F * air + 0.06F * crunch + 0.2F * slide + motion * (2 * weight.load(partialTick) - 0.15F * air * weight.reach(partialTick))
				+ 0.55F * stow + SKIM_SAT * skim + GRAB_DRAWN * grip + 0.25F * crash + 0.35F * getup;
		if (board) {
			stood = stood * UPRIGHT + HEEL_SAT * heel - TOE_STRAIGHT * toe;
		}
		float least = board ? 0.1F : 0.2F, most = 1.1F + 0.2F * stow, given = Mth.clamp(stood + state.shown.compress(partialTick) * 2, least, most);
		float knee = amount * given;
		// What a landing presses out of the legs comes to the body after them, and more of it.
		float late = Mth.clamp(stood + Body.FOLD * weight.fold(partialTick) * 2, least, most + 0.2F);
		// Down for a jump that they mean to turn over off, a skier is wound up the other way, and thrown into it as they go.
		float ahead = motion * weight.thrownOver(partialTick), aside = motion * weight.thrownSide(partialTick), round = motion * weight.thrownRound(partialTick);
		float fore = motion * weight.fore(partialTick) * Mth.DEG_TO_RAD, sway = motion * (weight.lean(partialTick) + weight.bank(partialTick)) * Mth.DEG_TO_RAD;
		if (board) {
			// What is to the side of the way that a board goes is in front of its rider or behind them, by where their
			// chest is, and what is ahead on it is to the one side of them or the other.
			float across = chest * sway, over = chest * aside;
			sway = -chest * fore;
			aside = -chest * ahead;
			fore = across;
			ahead = over;
		}
		float body = Mth.clamp(amount * Mth.lerp(share, given, late) * 1.1F + 0.3F * crunch + fore + 0.15F * stow
				+ THROWN_OVER * ahead - SKIM_UPRIGHT * skim - TOE_UP * toe + GRAB_BENT * grip + 0.25F * crash + 0.30F * getup, board ? -0.4F : -0.2F, 1.55F);
		float tilt = Mth.clamp(sway + THROWN_SIDE * aside + WOBBLE_TILT * wobble, -0.6F, 0.6F);
		float twist = Mth.clamp(motion * weight.twist(partialTick) * Mth.DEG_TO_RAD + THROWN_ROUND * round - (board ? state.shown.lead(partialTick) * amount * OPEN : 0), -0.8F, 0.8F);
		float spread = board ? amount * (ASTRIDE + 0.04F * slide) : amount * (0.05F + 0.15F * brake + 0.08F * slide) + planted * APART * Math.min(1, Math.abs(roll) / EDGED);
		// The end of a board that is to the left foot is its tail to one who rides it switch, and is up when its nose is down.
		float skiPitch = (board ? chest : 1) * (state.shown.pitch(partialTick) * amount - lean(player, partialTick)) * Mth.DEG_TO_RAD;
		// The legs are as long as ever, so the hips come down as the feet go forward. A board goes on its edge with
		// all of its rider, and it is where its nose points down from them that the snow is nearer to one foot.
		Legs legs = legs(knee, spread, board ? skiPitch : roll * Mth.DEG_TO_RAD, tilt, planted);
		float hipY = legs.hip();
		float hipZ = LEG * Mth.sin(body);
		Vector3f turned = torso(body, tilt, twist);
		float neckX = -LEG * Mth.cos(body) * Mth.sin(tilt), neckY = hipY - LEG * Mth.cos(body) * Mth.cos(tilt);
		// The eyes stay nearer to level than the body, look round ahead of a turning in the air, and for the ground when turning over.
		float over = Mth.clamp(weight.pitching(partialTick) / 8, -1, 1);
		float headX = stow * over * (over > 0 ? 0.4F : 0.5F), headY = motion * air * weight.twist(partialTick) * Mth.DEG_TO_RAD * 0.6F;
		float headZ = board ? 0 : planted * LEVEL * roll * Mth.DEG_TO_RAD - air * tilt / 2;
		float armX = Mth.lerp(air, Mth.lerp(tuck, -0.75F, -1.5F), -0.9F) - SKIM_ARMS_ON * skim * (1 - tuck);
		float armZ = Mth.lerp(air, Mth.lerp(tuck, 0.3F, -0.15F), 0.9F) + 0.15F * brake + 0.45F * slide + SKIM_ARMS_OUT * skim * (1 - tuck);
		if (board) {
			// With no poles to hold, the arms hang out over the nose and the tail, and are put out further to stay over a slide.
			armX = Mth.lerp(air, Mth.lerp(tuck, -0.3F, -0.7F), -0.5F) - HEEL_ARMS * heel;
			armZ = Mth.lerp(air, Mth.lerp(tuck, 0.8F, 0.3F), 1) + 0.3F * slide + SKIM_ARMS_OUT * skim * (1 - tuck);
		}
		// Folded up, the hands go to the shins; turning round fast, the arms are pulled in. What the body gives to a
		// landing the arms give after it, and they are thrown about by one that was not tidy.
		armX = Mth.lerp(pull, Mth.lerp(stow, armX, -1.1F), -0.5F);
		armZ = Mth.lerp(pull, Mth.lerp(stow, armZ, 0.1F), 0.15F);
		float dropped = motion * Mth.clamp(3 * weight.drop(partialTick), -0.5F, 0.5F);
		armX += dropped;
		armZ += Math.abs(dropped) + 0.5F * motion * weight.flailing(partialTick) + WOBBLE_ARMS * Math.abs(wobble);
		// The arms lead it: down and back to go over forwards, up to go over backwards, out to go over sideways, and round to go round.
		armX += (ahead > 0 ? ARMS_DOWN : ARMS_UP) * ahead;
		armZ += ARMS_OUT * Math.abs(aside);
		if (crash > 0F || getup > 0F) {
			armX = Mth.lerp(crash, armX, -0.4F) - 0.65F * getup;
			armZ += 0.85F * crash + 0.35F * getup;
		}
		float armSwing = Mth.clamp(motion * (0.6F * weight.swing(partialTick) + 0.8F * weight.flail(partialTick)) + ARMS_ROUND * round, -1.2F, 1.2F);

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
			float reach = (float) RiderState.POLE_REACH * 16 / 0.9375F;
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
		return new RiderPose(amount, knee, legs.kneeRight(), legs.kneeLeft(), body, turned.x, turned.y, turned.z, neckX, neckY, hipY, legs.hipRight(), legs.hipLeft(), hipZ,
				spread, board ? 0 : 0.22F * brake, skiPitch, headX, headY, headZ, armX, armZ, poleArmX, poleArmZ, armSwing, poleX + skiPitch, poleZ,
				grip, grab == null ? 1 : grab.hand, grab == null ? 0 : grab.armX, grab == null ? 0 : grab.armZ);
	}

	/**
	 * How far a rider is over the edge of their board that is under their toes, of as far as they get to be:
	 * which is to the right of where it points, their chest being there. Over the one under their heels, if it is
	 * less than nothing.
	 *
	 * @param roll    how far they lean, in degrees, to the right if positive
	 * @param planted how much the board is held to the snow, from 0 to 1: in the air it is on neither edge
	 */
	static float edge(float roll, float planted) {
		return planted * Mth.clamp(roll / EDGED, -1, 1);
	}

	/** Where the legs begin, between them and each of them, and how far each is swung forward: see {@link #legs}. */
	record Legs(float hip, float hipRight, float hipLeft, float kneeRight, float kneeLeft) {
	}

	/**
	 * Stands a leaning skier on both feet. They lean about the point between their feet, which would put one
	 * foot into the snow and take the other off it. So the leg on the outside of the turn stays as it is, the
	 * hips come down until its foot is on the snow, and the leg on the inside is swung forward until it is
	 * short enough: its ski leads, as it does.
	 *
	 * @param knee    how far the legs are swung forward before any of that, in radians
	 * @param spread  how far each is swung outward
	 * @param roll    how far the skier leans, in radians, to the right if positive
	 * @param tilt    how far the body over the hips is bent from the legs, in radians, to the right if positive: the hips are tipped with it
	 * @param planted how much the feet are held to the snow, from 0 to 1: in the air they are not, and hang from the hips
	 */
	static Legs legs(float knee, float spread, float roll, float tilt, float planted) {
		// A leg that is swung outward reaches less far down, and one that is swung forward stands on an edge of its foot.
		float thigh = LEG * Mth.cos(spread), out = LEG * Mth.sin(spread), whole = Mth.sqrt(thigh * thigh + HALF_FOOT * HALF_FOOT);
		float reach = thigh * Mth.cos(knee) + HALF_FOOT * Mth.sin(knee);
		float hip = 2 * LEG - LEG * Mth.cos(knee) - HALF_FOOT * Mth.sin(knee);
		float tipped = -HIP_X * Mth.sin(tilt), slope = planted * (float) Math.tan(roll), sunk = planted * tipped;
		// How much nearer the snow is to the right hip than it was, and further from the left one.
		float nearer = (-HIP_X + out * Mth.cos(knee)) * slope + sunk, down = Math.abs(nearer);
		float bent = knee;
		if (down > 1.0E-4F) {
			float straight = (float) Math.acos(Mth.clamp(reach / whole, -1, 1)), side = Math.signum(nearer);
			// The further forward the leg, the nearer its foot is to the middle, and the less the snow is out of its way there.
			for (int i = 0; i < 6; i++) {
				float need = reach - down - side * ((-HIP_X + out * Mth.cos(bent)) * slope + sunk);
				bent = Mth.clamp(knee + (float) Math.acos(Mth.clamp(need / whole, -1, 1)) - straight, knee, Math.max(knee, INSIDE));
			}
		}
		hip += down;
		return new Legs(hip, hip + tipped, hip - tipped, nearer > 0 ? bent : knee, nearer > 0 ? knee : bent);
	}

	/**
	 * How the body is turned about the model's axes, x and y and z, to be turned from the skis about its own
	 * length, then leant forward, then bent to the side: all in radians, forward and to the right if positive.
	 */
	static Vector3f torso(float lean, float tilt, float twist) {
		if (tilt == 0 && twist == 0) {
			return new Vector3f(lean, 0, 0);
		}
		// A part of a model is turned about z, then y, then x: where its own axes end up says by how much each.
		Quaternionf turned = new Quaternionf().rotationZ(-tilt).rotateX(lean).rotateY(twist);
		Vector3f side = turned.transform(new Vector3f(1, 0, 0)), up = turned.transform(new Vector3f(0, 1, 0)), front = turned.transform(new Vector3f(0, 0, 1));
		return new Vector3f((float) Math.atan2(up.z, front.z), (float) Math.asin(Mth.clamp(-side.z, -1, 1)), (float) Math.atan2(side.y, side.x));
	}

	/** Where an arm begins, which is on the body wherever that is turned to: the right arm for 1 and the left for -1. */
	public Vector3f shoulder(int side) {
		return new Vector3f(-5 * side, 2, 0).rotate(new Quaternionf().rotationZYX(bodyZ, bodyY, bodyX)).add(neckX, neckY, 0);
	}

	/**
	 * Where the weight of a skier who stands so is, as they are drawn before they are leant: in blocks from
	 * between their feet, upward, and behind if z is more than nothing. It is what they turn over about, and it
	 * comes down as they fold up.
	 */
	public Vector3f middle() {
		float armY = neckY + 2 * Mth.cos(body) + HAND / 2 * Mth.cos(armX) * Mth.cos(armZ), armBack = 2 * Mth.sin(body) + HAND / 2 * Mth.sin(armX);
		float legY = (hipRight + hipLeft + LEG / 2 * (Mth.cos(kneeRight) + Mth.cos(kneeLeft))) / 2;
		float legBack = hipZ - LEG / 4 * (Mth.sin(kneeRight) + Mth.sin(kneeLeft));
		float x = HEAD * neckX + BODY * neckX / 2 + ARMS * neckX;
		float y = HEAD * (neckY - 4) + BODY * (neckY + hipY) / 2 + ARMS * armY + LEGS * legY;
		float z = BODY * hipZ / 2 + ARMS * armBack + LEGS * legBack;
		return new Vector3f(-x, 2 * LEG - y, z).mul(0.9375F / 16);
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

	/** How far above the feet the point is that a skier turns over about, in blocks, if their body is held stiff. */
	public static final float MIDDLE = 0.9F;

	/**
	 * The point that a player turns over about in the air, from their feet as they are drawn, turned to face as
	 * they do and no more than that: where their weight is, standing as they stand and leant as they lean. The
	 * model, the skis under the eyes and the view all turn over about this, and so stay together.
	 */
	public static Vector3f pivot(Player player, float partialTick) {
		Vector3f pivot = new Vector3f(0, MIDDLE, 0);
		RiderPose stance = of(player, partialTick);
		float share = Math.min(1, stance.amount() * ClientConfig.body / 100F);
		if (share <= 0) {
			return pivot;
		}
		return pivot.lerp(stance.middle().rotateY(sideways(player, partialTick)).rotateX(-lean(player, partialTick) * Mth.DEG_TO_RAD)
				.rotateZ(-roll(player, partialTick) * Mth.DEG_TO_RAD), share);
	}

	/**
	 * How far a player is turned from the way that they go, about their own height and in radians, to the left
	 * if more than nothing: on skis not at all, and on a board by {@link #SIDEWAYS} to the right, or to the left
	 * if that is where their chest is.
	 */
	public static float sideways(Player player, float partialTick) {
		RiderState state = RiderState.of(player);
		return state.gear == Gear.BOARD ? -SIDEWAYS * state.chest * state.shown.amount(partialTick) : 0;
	}

	/**
	 * Leans a player about their feet: into the turn, and down the hill. One turning over in the air does that
	 * about their middle. One on a board is turned to stand across it. To be done before the model is flipped.
	 */
	public static void lean(PoseStack pose, Player player, float partialTick) {
		lean(pose, player, partialTick, pivot(player, partialTick));
	}

	/** @param middle where the middle of the player is, from where they are being drawn */
	public static void lean(PoseStack pose, Player player, float partialTick, Vector3f middle) {
		lean(pose, player, partialTick, middle, Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot));
	}

	/** Uses the renderer's actual yaw, so its vanilla rotation is replaced exactly by the world attitude. */
	public static void lean(PoseStack pose, Player player, float partialTick, Vector3f middle, float yBodyRot) {
		RiderState state = RiderState.of(player);
		pose.translate(middle.x, middle.y, middle.z);
		pose.mulPose(Attitude.modelRotation(state.attitude(partialTick), yBodyRot));
		pose.translate(-middle.x, -middle.y, -middle.z);
		pose.mulPose(Axis.ZP.rotationDegrees(-roll(player, partialTick)));
		pose.mulPose(Axis.XP.rotationDegrees(-lean(player, partialTick)));
		// Innermost, so that it is still the way they go that they lean along and across.
		float sideways = sideways(player, partialTick);
		if (sideways != 0) {
			pose.mulPose(Axis.YP.rotation(sideways));
		}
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
		Vector3f middle = pivot(player, partialTick);
		RiderState state = RiderState.of(player);
		if (!state.turning(partialTick) || !ownView(player)) {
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
				(float) (Mth.lerp(partialTick, player.yo, player.getY()) + state.shown.lift(player, partialTick) - eye.y) - drawn.m31(),
				(float) (Mth.lerp(partialTick, player.zo, player.getZ()) - eye.z) - drawn.m32()).rotateY(-facing).add(middle).div(scale);
		return found.distance(middle) < 1 ? found : middle;
	}

	/** How far a player is drawn leaning into the turn, in degrees. */
	public static float roll(Player player, float partialTick) {
		float roll = RiderState.of(player).shown.roll(partialTick);
		return ownView(player) ? under(roll, SWAY) : roll;
	}

	/** How far a player is drawn leaning down the hill, in degrees. */
	public static float lean(Player player, float partialTick) {
		float lean = RiderState.of(player).shown.lean(partialTick);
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
