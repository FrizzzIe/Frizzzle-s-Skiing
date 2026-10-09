package dev.ski;

import java.util.function.BiConsumer;

import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;

import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;

/**
 * A player's skiing: whether they are at it, what {@link SkiPhysics} needs to remember from tick to tick, and
 * the smoothed quantities that the view and the model are drawn from.
 *
 * <p>Next to nothing here is sent over the network. The player's own client runs the physics; for everyone
 * else, and on the server, the state is worked out from how the player is seen to move. The client's body
 * attitude is sent separately: see {@link SkiAttitudePayload}.
 */
public final class SkiState {
	/**
	 * How far below and above their feet a skier may be shown. The feet stand on the highest block under them,
	 * which on a slope is the next step up, so the smooth ground is mostly below; and they stay on the blocks
	 * for the first and the last of a flight, when the skier is already or still above them.
	 */
	private static final double SINK = 1.25, RISE = 1.6;
	/** How deep a skier is shown to run in powder snow, in blocks. They are held up by it all the same. */
	private static final float POWDER = 0.4F;
	/**
	 * On water and lava the skis ride in the top of it, this deep; and deeper by up to {@link #SETTLE} as the
	 * speed that holds them up runs out, over the last {@link #SETTLING} of it, for the skier to see that it does.
	 */
	private static final float WASH = 0.04F, SETTLE = 0.14F;
	private static final double SETTLING = 0.2;
	/**
	 * A skier on water stands back on their skis to keep the tips of them up and out of it: how far up the tips
	 * are held, and how far back the whole of the skier leans from where they would stand on snow, in degrees.
	 */
	private static final float PLANING = 7, BACK = 9;
	private static final int HISTORY = 4;
	/**
	 * A stroke of the poles, both at once. They are reached forward and put in the ground by the feet, and stay
	 * there, pushed on, until the skier has slid this many blocks past them: that is as far as arms and poles
	 * go. At a crawl it is over after {@link #POLE_TICKS} all the same. Then they are swung forward again.
	 */
	public static final double POLE_REACH = 1.25;
	private static final int POLE_TICKS = 6;
	/** How much of the reaching forward and of the swinging forward is done in a tick. */
	private static final float REACHING = 1 / 4F, SWINGING = 1 / 6F;
	/** How far the legs are bent for a jump, in blocks. */
	private static final float GATHERED = 0.18F;
	/**
	 * Of a skier seen from outside: how much of their speed may be seen to go sideways without that being a
	 * slide, the eyes that their skis turn after having been seen a little late; the slide from which their
	 * edges are taken to have let go, and the one down to which they are taken to stay so; and the most that
	 * edges that slide are taken to push.
	 */
	private static final double UNSURE = 0.1, LET_GO = 0.2, CAUGHT = 0.06, PUSHED = 0.06;
	/** The slide from which a skier stands as one who slides, and how much more of it has them do so altogether. */
	private static final double SLIDES = 0.03, SLIDING = 0.3;

	/** Set by the client to add particles and sounds, called at the end of the tick of a player seen skiing. */
	@Nullable
	public static BiConsumer<Player, SkiState> clientHook;

	// What the player is doing.

	/** Whether the player moves as a skier: set on reaching snow, ice or grass on skis, cleared on coming to rest off them. */
	public boolean skiing;
	public boolean airborne;
	public boolean braking;
	public boolean tucking;
	/** Whether the skier pushes themselves along with the poles. */
	public boolean poling;
	/**
	 * Whether water and lava are ground to the skier, who goes fast enough over them to be held up: see
	 * {@link SkiPhysics#SKIM}. They are then in the way of the player of this client as ground is, and of no
	 * other, who are only seen to be where that player says.
	 */
	public boolean floats;
	/** Whether the poles were put in the ground this tick. */
	public boolean struck;
	/** Horizontal speed, in blocks per tick. */
	public double speed;
	/** Speed at which the skis slip sideways, before their edges have taken off it what they hold. */
	public double skid;
	/**
	 * How hard the skier is pushed sideways in this tick, which is what the edges took off that less what the
	 * hill put there, and the speed at which the skis go sideways for all that: both to the right if positive.
	 */
	public double held, slide;
	/** Whether their edges have let go, and they slide; and whether it was in this tick that they did. */
	public boolean drifting, loosed;
	/** The way the skis point, in degrees like a yaw but not wrapped, and how much that changed this tick. */
	public float heading;
	public float turn;
	/** How hard the skier came down or ran into something this tick, as a speed. */
	public float impact;
	/** The impact of the last tick, left for the client hook. */
	public float hit;
	/**
	 * Which way the skier throws their weight, and how hard: forward up to 1 and back down to -1, and to the
	 * right up to 1 and to the left down to -1. Set by the client that moves them, from its keys, which are all
	 * or nothing, or from the sticks of a radio, which are not.
	 */
	public float weight, side;
	/** The radio's yaw stick, about the body's head-to-feet axis; mouse yaw remains a world-axis input. */
	public float yaw;
	/**
	 * Which way a skier who is down for a jump means to turn over off it, as {@link #weight} and {@link #side}
	 * and {@link #yaw} have them turn over in the air. Set as {@link #weight} is, by what can say so before the
	 * jump is made: the keys that throw the weight, which have nothing else to do on the ground, and the sticks
	 * of a radio that has something else than them to jump by. They are drawn wound up against it, and leave
	 * the ground turning: see {@link SkiPhysics#throwOver}.
	 */
	public float readyWeight, readySide, readyYaw;
	/** Client-selected body rate limit, as a share of the original maximum including a tuck. */
	public float airRateScale = 1;
	/** Whether the radio supplies movement this tick, with tucking controlled by high throttle. */
	public boolean radioControlled;
	/** Whether the skier lets their legs up slowly, having bent them for a jump, and so does not make it. Set as {@link #weight} is. */
	public boolean eased;
	/** How far the skis are turned in when the skier brakes, and so how hard they do, from 0 to 1. Set as {@link #weight} is. */
	public float plough = 1;
	/** Integrated body-axis pitch and roll in this flight, in degrees, and their rates in degrees per tick. */
	public float flip, spin;
	public float wheel, wheeling;
	/** Integrated body-axis yaw and its rate. These counters are independent of the quaternion's full turns. */
	public float twist, yawing;
	/** Radio yaw for the optional level view, which turns horizontally even during a body-axis trick. */
	public float levelYaw;
	/** Full body-to-world attitude, independent of the mouse's horizontal heading. */
	public final Quaternionf attitude = new Quaternionf();
	private final Quaternionf toldAttitude = new Quaternionf();
	private boolean attitudeTold;
	/**
	 * What was landed this tick: the turns head over heels, forwards if positive; the turns over sideways, to
	 * the right if positive; how far round the skis were turned, in degrees and to the nearest half turn, to the
	 * right if positive; and whether that was done leaning well over, forwards if 1 and any other way if -1.
	 */
	public int landed, rolled, spun, corked;
	/** Whether it was not the skis that landed. */
	public boolean crashed;

	// What the physics keeps.

	/** Whether {@link SkiPhysics} moved the player this tick, and whether it did the tick before. */
	boolean ran;
	boolean running;
	/** Whether the skier is pressed to the ground, as opposed to merely near enough to it to keep an edge in. */
	boolean contact;
	/** What the ground last stood on was. */
	SkiTerrain.Surface surface = SkiTerrain.Surface.SNOW;
	/** The height of the skier over smoothed ground: what the eye should see, where the feet go by blocks. */
	double height;
	/** The height of the smoothed ground under the skier, or NaN if there is none near. */
	double ground = Double.NaN;
	/** Vertical speed: that of following the ground, or of flying. */
	double climb;
	/** The vertical speed last given to the entity, to tell a jump by. */
	double sentClimb;
	/** The rise of the ground per block, smoothed over time. */
	double gradX, gradZ;
	/** The height that the skier last came down from at speed, and the lowest that they have been since. */
	double from, low;
	/** What the snow took of the speed that hills gave, kept to be had back, as energy: see {@link SkiPhysics#SAVED}. */
	double store;
	/** How much of the tick to come the poles are in the ground and pushed on, from 0 to 1. */
	double planted;
	/** How far down the skier has gone for a jump, from 0 to 1, with the key for it held. */
	double gather;
	/** For how many ticks the skier has been in the air, and whether it was a jump that took them there. */
	int aloft;
	boolean sprung;
	/** The furthest from upright that the skier has been in this flight, in degrees: more than none if that was mostly forwards, less if not. */
	float askew;

	// What is drawn, with the values of the tick before to interpolate from.

	private float amount, amountO;
	private float roll, rollO;
	private float pitch, pitchO;
	private float tuck, tuckO;
	private float brake, brakeO;
	private float slid, slidO;
	private float air, airO;
	private final Quaternionf shownAttitude = new Quaternionf(), shownAttitudeO = new Quaternionf();
	private float shownHeading, shownHeadingO;
	private float shownLevelYaw, shownLevelYawO;
	private float sunk, sunkO;
	private float skim, skimO;
	private float rush, rushO;
	private float compress, compressO, compressSpeed;
	private double phase, phaseO;
	private double shown, shownO;
	private float stroke, strokeO;
	private float drive, driveO;
	private float stored, storedO;
	/** What the body does over the legs, and what it is told of the skier to do it by. */
	private final SkiBody body = new SkiBody();
	private final SkiBody.Seen told = new SkiBody.Seen();
	private final Vector3f turned = new Vector3f(), leant = new Vector3f();

	private boolean seen;
	private double lastX, lastY, lastZ, lastClimb, earlierClimb;
	/** The speed of late and of longer, of a skier seen from outside, and for how many ticks more they count as keeping it up. */
	private double pace, trend;
	private int kept;
	private boolean wasAirborne, wasDrifting;
	private final double[] pastX = new double[HISTORY], pastZ = new double[HISTORY];

	public static SkiState of(Player player) {
		return ((SkiPlayer) player).ski$state();
	}

	/** Whether a player is in a state to ski at all. */
	public static boolean able(Player player) {
		return SkisItem.wornBy(player) && player.isAlive() && !player.isSpectator() && !player.getAbilities().flying && !player.isPassenger()
				&& !player.isFallFlying() && !player.isInWater() && !player.isInLava() && !player.isSwimming() && !player.onClimbable() && !player.isSleeping();
	}

	/** Whether a player has a pole in a hand: one that holds something else has put its pole away. */
	public static boolean pole(Player player, InteractionHand hand) {
		return player.getItemInHand(hand).isEmpty();
	}

	/** To be called at the end of a player's tick, on either side. */
	public void tick(Player player) {
		double x = player.getX(), y = player.getY(), z = player.getZ();
		double dx = x - lastX, dy = y - lastY, dz = z - lastZ;
		boolean moved = !seen || dx * dx + dy * dy + dz * dz > 64;
		if (moved) {
			dx = dy = dz = 0;
			for (int i = 0; i < HISTORY; i++) {
				pastX[i] = x;
				pastZ[i] = z;
			}
		}
		boolean physics = ran;
		running = ran;
		ran = false;
		if (physics) {
			face(player);
		} else {
			speed = Math.sqrt(dx * dx + dz * dz);
			floats = speed >= SkiPhysics.SKIM;
			airborne = !player.onGround();
			slide = 0;
			if (skiing && !moved && player.level().isClientSide) {
				// Nobody says which way their skis point. They turn after the eyes, as the physics has them do, and
				// what the skier is then seen to go across them is a slide.
				turn = SkiPhysics.turn(player.getYRot() - heading, airborne);
				heading += turn;
				face(player);
				float yaw = heading * Mth.DEG_TO_RAD;
				double across = -dx * Mth.cos(yaw) - dz * Mth.sin(yaw);
				if (!airborne) {
					slide = Math.copySign(Math.max(0, Math.abs(across) - UNSURE * speed), across);
				}
			} else {
				turn = moved ? 0 : Mth.wrapDegrees(player.yBodyRot - heading);
				heading = player.yBodyRot;
			}
			skid = Math.abs(slide);
			drifting = skid > (drifting ? CAUGHT : LET_GO);
			// Edges that hold push as hard as the turn takes, and edges that slide push against the slide.
			held = speed * turn * Mth.DEG_TO_RAD - Mth.clamp(slide, -PUSHED, PUSHED);
			if (skiing && attitudeTold) {
				attitude.set(toldAttitude);
			} else {
				attitude.set(SkiAttitude.upright(heading));
				attitudeTold = false;
			}
			flip = wheel = twist = spin = wheeling = yawing = 0;
			gather = 0;
			braking = false;
			tucking = player.isCrouching();
			height = y;
			climb = dy;
			pace = moved ? speed : pace + (speed - pace) * 0.2;
			trend = moved ? speed : trend + (speed - trend) * 0.05;
			// Between one stroke and the next there is some slowing, which is not giving up.
			kept = pace > trend - 0.004 ? 8 : Math.max(0, kept - 1);
			poling = false;
			ground = Double.NaN;
			if (skiing && player.level().isClientSide) {
				SkiTerrain.Fit fit = SkiTerrain.fit(player.level(), x, y, z, floats);
				ground = fit.valid() ? fit.height() : Double.NaN;
				if (fit.valid()) {
					gradX += (fit.gradX() - gradX) * 0.5;
					gradZ += (fit.gradZ() - gradZ) * 0.5;
				} else {
					gradX *= 0.5;
					gradZ *= 0.5;
				}
				if (!airborne) {
					climb = gradX * dx + gradZ * dz;
					height = fit.valid() ? fit.height() : y;
					if (wasAirborne) {
						impact = (float) Math.max(0, (climb - lastClimb) / Math.sqrt(1 + gradX * gradX + gradZ * gradZ));
					}
					// Nobody says whether they are pushing. Whoever keeps up a speed that poles could have given them, on
					// ground that is not giving it to them, is taken to be.
					SkiTerrain.Surface on = SkiTerrain.surface(player);
					poling = !tucking && kept > 0 && pace > 0.03 && climb > -0.1 * speed && pace < (on.stroke > 0 ? SkiPhysics.POLE_SPEED : on.push + 0.02);
				}
			}
		}

		loosed = drifting && !wasDrifting;
		wasDrifting = drifting;

		if (!able(player)) {
			skiing = false;
			attitudeTold = false;
			attitude.set(SkiAttitude.upright(heading));
		} else if (player.onGround()) {
			if (SkiTerrain.surface(player).skiable()) {
				skiing = true;
			} else if (speed < 0.08) {
				// Off anything that slides the skis grind to a halt, and then it is back to walking.
				skiing = false;
			}
		}
		// Nobody is held up on water who does not ski.
		floats &= skiing;

		pole();

		rememberAttitude(moved);

		if (player.level().isClientSide) {
			draw(player, y, moved, gradX * dx + gradZ * dz);
			if (clientHook != null && (skiing || amount > 0)) {
				clientHook.accept(player, this);
			}
		}
		impact = 0;
		landed = rolled = spun = corked = 0;
		crashed = false;

		System.arraycopy(pastX, 0, pastX, 1, HISTORY - 1);
		System.arraycopy(pastZ, 0, pastZ, 1, HISTORY - 1);
		pastX[0] = x;
		pastZ[0] = z;
		lastX = x;
		lastY = y;
		lastZ = z;
		earlierClimb = lastClimb;
		lastClimb = climb;
		wasAirborne = airborne;
		seen = true;
	}

	/** On landing the skis face where the body does. Rebase the mouse without changing the world attitude. */
	void landFacing(Player player) {
		float next = SkiAttitude.heading(attitude, heading), change = next - heading;
		heading = next;
		shownHeading += change;
		shownHeadingO += change;
		levelYaw -= change;
		shownLevelYaw -= change;
		shownLevelYawO -= change;
		player.setYRot(player.getYRot() + change);
		player.yRotO += change;
		player.yBodyRotO += change;
		player.yHeadRot += change;
		player.yHeadRotO += change;
	}

	public void acceptAttitude(Quaternionfc rotation) {
		toldAttitude.set(SkiAttitude.normalized(rotation.x(), rotation.y(), rotation.z(), rotation.w()));
		attitudeTold = true;
	}

	/** Keep the previous world attitude across landings; wrapping counters must never change interpolation. */
	void rememberAttitude(boolean reset) {
		shownAttitudeO.set(reset ? attitude : shownAttitude);
		shownAttitude.set(attitude);
		shownHeadingO = reset ? heading : shownHeading;
		shownHeading = heading;
		shownLevelYawO = reset ? levelYaw : shownLevelYaw + 360 * Math.round((levelYaw - shownLevelYaw) / 360);
		shownLevelYaw = levelYaw;
	}

	/** Turns the body the way the skis point, which is not always the way the player happens to be moving. */
	private void face(Player player) {
		player.yBodyRot = heading;
		while (player.yBodyRot - player.yBodyRotO < -180) {
			player.yBodyRotO -= 360;
		}
		while (player.yBodyRot - player.yBodyRotO >= 180) {
			player.yBodyRotO += 360;
		}
	}

	/** Moves the poles a tick on. */
	private void pole() {
		strokeO = stroke;
		driveO = drive;
		struck = false;
		planted = 0;
		if (!poling || !skiing || airborne) {
			// Wherever in a stroke the arms were, they go back to how they are held.
			drive = Mth.approach(drive, 0, 0.2F);
			return;
		}
		if (drive <= 0) {
			// Begun with the arms on their way up already, and so in the ground in no time.
			stroke = strokeO = 0.5F;
		}
		drive = Mth.approach(drive, 1, 0.25F);
		// The faster the ground goes by, the sooner a pole that is in it is left behind.
		float push = (float) Math.max(speed / POLE_REACH, 1.0 / POLE_TICKS);
		if (stroke < 1) {
			stroke = Math.min(1, stroke + REACHING);
			struck = stroke >= 1;
		} else if (stroke < 2) {
			stroke = Math.min(2, stroke + push);
		} else if ((stroke += SWINGING) > 3 - 1.0E-3F) {
			stroke = 0;
			strokeO -= 3;
		}
		if (stroke >= 1 && stroke < 2) {
			planted = Math.min(1, (2 - stroke) / push);
		}
	}

	/**
	 * Moves what is drawn a tick on.
	 *
	 * @param rise how fast the ground went up under the skier in this tick, as they went over it
	 */
	private void draw(Player player, double y, boolean moved, double rise) {
		amountO = amount;
		rollO = roll;
		pitchO = pitch;
		tuckO = tuck;
		brakeO = brake;
		slidO = slid;
		airO = air;
		rushO = rush;
		compressO = compress;
		phaseO = phase;
		shownO = shown;
		sunkO = sunk;
		skimO = skim;
		storedO = stored;
		hit = impact;

		amount = Mth.approach(amount, skiing ? 1 : 0, 0.15F);
		if (amount <= 0 && amountO <= 0) {
			roll = pitch = tuck = brake = slid = air = rush = compress = compressSpeed = sunk = skim = stored = 0;
			shown = shownO = y;
			body.rest();
			return;
		}
		// Vanilla's walking bob has no business on skis.
		player.bob *= 1 - amount;

		float yaw = heading * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);

		// Lean against the edges as hard as they push: tan(lean) = what they take off the speed in a tick / gravity.
		// In a turn that is into it, by the speed and how fast the turn is; in a slide it is away from where the
		// slide goes, whether the skis turn or not; and held across a hill, the skier stands upright.
		float rollTarget = 0;
		if (skiing) {
			rollTarget = airborne ? Mth.clamp(turn * 1.5F, -15, 15) : Mth.clamp((float) Math.atan(held / 0.09) * Mth.RAD_TO_DEG, -40, 40);
		}
		roll += (rollTarget - roll) * 0.25F;

		// Nose down with the slope. In the air the skis are held about level, tips up a little on the way up, and
		// laid along the ground as it comes up to meet them: its slope is forgotten when there is none near below.
		// On water the tips are held up out of it.
		SkiTerrain.Surface on = skiing && !airborne ? SkiTerrain.surface(player) : SkiTerrain.Surface.NONE;
		float pitchTarget = 0;
		if (skiing) {
			pitchTarget = (float) -Math.atan(gradX * headX + gradZ * headZ) * Mth.RAD_TO_DEG;
			if (airborne) {
				pitchTarget += Mth.clamp((float) -Math.atan2(climb, Math.max(speed, 0.2)) * Mth.RAD_TO_DEG * 0.25F, -10, 6);
			} else if (on.fluid()) {
				pitchTarget -= PLANING;
			}
		}
		pitch += (Mth.clamp(pitchTarget, -50, 50) - pitch) * 0.3F;

		tuck = Mth.approach(tuck, skiing && tucking ? 1 : 0, 0.12F);
		// Skis that slide sideways are side by side, however hard they brake: it is one or the other.
		float slides = skiing && !airborne ? (float) Mth.clamp((Math.abs(slide) - SLIDES) / SLIDING, 0, 1) : 0;
		slid += (slides - slid) * 0.3F;
		brake = Mth.approach(brake, skiing && braking && !airborne ? (1 - slides) * Mth.clamp(running ? plough : 1, 0, 1) : 0, 0.2F);
		air = Mth.approach(air, skiing && airborne ? 1 : 0, 0.2F);
		skim = Mth.approach(skim, on.fluid() ? 1 : 0, 0.15F);
		float deep = on == SkiTerrain.Surface.POWDER ? POWDER : on.fluid() ? WASH + SETTLE * (float) Mth.clamp(1 - (speed - SkiPhysics.SKIM) / SETTLING, 0, 1) : 0;
		sunk += (deep - sunk) * 0.3F;
		rush += ((float) speed - rush) * 0.3F;
		// Only the client that moves a skier knows what they have kept.
		stored += ((running ? (float) (store / SkiPhysics.STORE_MOST) : 0) - stored) * 0.3F;
		if (!airborne) {
			phase += speed * 2.2;
		}

		// The legs are a spring: they give on landing and where the ground turns upward, then push back. Bent
		// for a jump, they are held down against it, and it is the spring that straightens them.
		float push = impact * 0.6F;
		if (!airborne && !wasAirborne && !moved) {
			push += (float) Mth.clamp(climb - lastClimb, -0.3, 0.3) * 0.6F;
		}
		compressSpeed += push;
		compressSpeed -= (compress - (float) gather * GATHERED) * 0.22F + compressSpeed * 0.3F;
		compress = Mth.clamp(compress + compressSpeed, -0.12F, 0.4F);

		// The rest of the body goes by what the legs do, and by how it is seen to turn over: see SkiBody.
		if (moved) {
			body.rest();
		}
		told.skiing = skiing;
		told.airborne = airborne;
		told.roll = roll;
		told.edge = airborne ? 0 : rollTarget;
		told.turn = turn;
		told.speed = speed;
		told.slide = slide;
		told.climb = climb;
		told.rise = rise;
		told.clear = height - ground;
		told.compress = compress;
		told.gather = (float) gather;
		told.sprung = sprung;
		told.readyOver = readyWeight;
		told.readySide = readySide;
		told.readyRound = readyYaw;
		SkiAttitude.turned(shownAttitudeO, shownAttitude, turned);
		told.pitching = turned.x;
		told.rolling = turned.y;
		told.yawing = turned.z;
		SkiAttitude.lean(shownAttitudeO, leant);
		told.tiltRight = leant.x;
		told.tiltAhead = leant.y;
		body.tick(told);

		// Follow the smooth height, keeping the motion going between its corrections.
		shown = moved || amountO <= 0 ? height : height * 0.7 + (shown + climb) * 0.3;
		shown = Mth.clamp(shown, y - SINK, y + RISE);
		if (moved || amountO <= 0) {
			shownO = shown;
		}
	}

	/**
	 * The fall that a skier should be hurt for, having come down {@code distance}: only the part of the speed
	 * that goes into the ground counts, so landing on a slope that falls away is soft.
	 */
	public float fallDistance(Player player, float distance) {
		SkiTerrain.Surface on = distance <= 0 || !SkisItem.wornBy(player) || !seen ? SkiTerrain.Surface.NONE : SkiTerrain.surface(player);
		if (!on.skiable()) {
			return distance;
		}
		if (on.fluid()) {
			// Water is soft to whoever is on top of it as it is to whoever is in it, and lava too.
			return 0;
		}
		SkiTerrain.Fit fit = SkiTerrain.fit(player.level(), player.getX(), player.getY(), player.getZ(), false);
		if (!fit.valid()) {
			return distance;
		}
		double vx = (player.getX() - pastX[HISTORY - 1]) / HISTORY, vz = (player.getZ() - pastZ[HISTORY - 1]) / HISTORY;
		// No faster down than the fall would have got to, nor much faster than the skier was seen to come: one who flies is held up by the air.
		double vy = -Math.min(Math.sqrt(2 * SkiPhysics.GRAVITY * distance), Math.max(0, -Math.min(lastClimb, earlierClimb)) + 1.5 * SkiPhysics.GRAVITY);
		double into = -(vy - fit.gradX() * vx - fit.gradZ() * vz) / Math.sqrt(1 + fit.gradX() * fit.gradX() + fit.gradZ() * fit.gradZ());
		return into <= 0 ? 0 : (float) Math.min(distance, into * into / (2 * SkiPhysics.GRAVITY));
	}

	// For drawing, at a point between the last tick and this.

	/** How much of a skier the player is, from 0 to 1. */
	public float amount(float partialTick) {
		return Mth.lerp(partialTick, amountO, amount);
	}

	/** Sideways lean in degrees, to the right if positive. */
	public float roll(float partialTick) {
		return Mth.lerp(partialTick, rollO, roll);
	}

	/** How far the ground ahead falls away, or the flight path does, in degrees. */
	public float pitch(float partialTick) {
		return Mth.lerp(partialTick, pitchO, pitch);
	}

	public float tuck(float partialTick) {
		return Mth.lerp(partialTick, tuckO, tuck);
	}

	/** How far the skis are turned in to a snowplough, from 0 to 1. */
	public float brake(float partialTick) {
		return Mth.lerp(partialTick, brakeO, brake);
	}

	/** How far the skier is thrown into a slide, with their skis going sideways, from 0 to 1. */
	public float slide(float partialTick) {
		return Mth.lerp(partialTick, slidO, slid);
	}

	public float air(float partialTick) {
		return Mth.lerp(partialTick, airO, air);
	}

	/**
	 * How far through a stroke of the poles the skier is: reaching forward up to 1, when the poles go in, pushing
	 * on them up to 2, when they come out, and swinging them forward again up to 3.
	 */
	public float stroke(float partialTick) {
		float at = Mth.lerp(partialTick, strokeO, stroke);
		return at < 0 ? at + 3 : at;
	}

	/** How much the arms are given over to the poles, from 0 to 1. */
	public float drive(float partialTick) {
		return Mth.lerp(partialTick, driveO, drive);
	}

	/** How deep the skier runs in powder snow, or in the top of water, in blocks. */
	public float sunk(float partialTick) {
		return Mth.lerp(partialTick, sunkO, sunk);
	}

	/** How much the skier is one who rides on water or lava, and stands as such, from 0 to 1. */
	public float skim(float partialTick) {
		return Mth.lerp(partialTick, skimO, skim);
	}

	/** Body-to-world attitude interpolated along the shortest quaternion arc. Returns a copy. */
	public Quaternionf attitude(float partialTick) {
		return new Quaternionf(shownAttitudeO).slerp(shownAttitude, Mth.clamp(partialTick, 0, 1)).normalize();
	}

	public boolean turning(float partialTick) {
		return Math.abs(SkiAttitude.viewRotation(attitude(partialTick), heading(partialTick)).w) < 0.999999F;
	}

	/** The horizontal mouse heading used as the baseline for the eyes, before the body's rotation. */
	public float heading(float partialTick) {
		return Mth.lerp(Mth.clamp(partialTick, 0, 1), shownHeadingO, shownHeading);
	}

	/** A level view preserves the previous horizontal yaw controls while omitting the body's pitch and roll. */
	public Quaternionf viewRotation(float partialTick, boolean level) {
		return level ? SkiAttitude.upright(Mth.lerp(Mth.clamp(partialTick, 0, 1), shownLevelYawO, shownLevelYaw))
				: SkiAttitude.viewRotation(attitude(partialTick), heading(partialTick));
	}

	/** How much the skier has kept of what hills gave and snow took, from none to all there can be: see {@link SkiPhysics#SAVED}. */
	public float stored(float partialTick) {
		return Mth.lerp(partialTick, storedO, stored);
	}

	/** Smoothed speed. */
	public float rush(float partialTick) {
		return Mth.lerp(partialTick, rushO, rush);
	}

	/** How far the legs are pressed together, in blocks. */
	public float compress(float partialTick) {
		return Mth.lerp(partialTick, compressO, compress);
	}

	/** What the rest of the body does over the legs. */
	public SkiBody body() {
		return body;
	}

	/** Distance covered on the snow, scaled for the chatter of the skis. */
	public double phase(float partialTick) {
		return Mth.lerp(partialTick, phaseO, phase);
	}

	/**
	 * How far forward the whole body leans, in degrees: with the slope, and more in a tuck. In the air it stands
	 * over the skis, and on water it leans back, as less than none.
	 */
	public float lean(float partialTick) {
		return amount(partialTick) * (6 - 4 * air(partialTick) + Mth.clamp(pitch(partialTick) * 0.8F, -8, 40) + tuck(partialTick) * 8 - skim(partialTick) * BACK);
	}

	/** How far above the player's feet, which go from block to block, the skier is to be shown. */
	public double lift(Player player, float partialTick) {
		if (amount <= 0 && amountO <= 0) {
			return 0;
		}
		return Mth.clamp(Mth.lerp(partialTick, shownO, shown) - Mth.lerp(partialTick, player.yo, player.getY()), -SINK, RISE) - sunk(partialTick);
	}
}
