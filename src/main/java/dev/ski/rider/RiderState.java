package dev.ski.rider;

import java.util.function.BiConsumer;

import dev.ski.core.rider.Forces;
import dev.ski.core.rider.Penalties;
import dev.ski.core.terrain.Crust;
import dev.ski.core.terrain.Powder;
import dev.ski.core.terrain.Surface;
import dev.ski.compat.microvoxel.DeepSnow;
import dev.ski.network.AttitudePayload;
import dev.ski.terrain.Terrain;
import dev.ski.terrain.WallSurface;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3f;

import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * A player's skiing: whether they are at it, and what {@link Physics} needs to remember from tick to tick.
 * What the view and the model are drawn from is smoothed out of it into {@link Shown}.
 *
 * <p>Next to nothing here is sent over the network. The player's own client runs the physics; for everyone
 * else, and on the server, the state is worked out from how the player is seen to move. The client's body
 * attitude is sent separately: see {@link AttitudePayload}.
 */
public final class RiderState {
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
	/**
	 * Of a skier seen from outside: how much of their speed may be seen to go sideways without that being a
	 * slide, the eyes that their skis turn after having been seen a little late; the slide from which their
	 * edges are taken to have let go, and the one down to which they are taken to stay so; and the most that
	 * edges that slide are taken to push.
	 */
	private static final double UNSURE = 0.1, LET_GO = 0.2, CAUGHT = 0.06, PUSHED = 0.06;

	/** Set by the client to add particles and sounds, called at the end of the tick of a player seen skiing. */
	@Nullable
	public static BiConsumer<Player, RiderState> clientHook;

	// What the player is doing.

	/** Whether the player moves as a skier: set on reaching snow, ice or grass on skis, cleared on coming to rest off them. */
	public boolean skiing;
	/** What they stand on, or last stood on. */
	public Gear gear = Gear.SKIS;
	public boolean airborne;
	public boolean braking;
	public boolean tucking;
	/** Whether the skier pushes themselves along with the poles. */
	public boolean poling;
	/**
	 * Whether water and lava are ground to the skier, who goes fast enough over them to be held up: see
	 * {@link Physics#SKIM}. They are then in the way of the player of this client as ground is, and of no
	 * other, who are only seen to be where that player says.
	 */
	public boolean floats;
	/** Whether the poles were put in the ground this tick. */
	public boolean struck;
	/** Horizontal speed, in blocks per tick. */
	public double speed;
	/**
	 * How far down the skis are in the deep snow of Microvoxel, in blocks, going there a little at a time: see
	 * {@link Powder}. It is in how they are seen and what holds them back; what holds them up is the ground, which
	 * nothing changes.
	 */
	public double sunk;
	/**
	 * How deep the trench is that the skis leave in that powder, in blocks, going there a little at a time: deeper
	 * than they sink, as snow is pushed aside too. It is only drawn, by each client, as banks along their track.
	 */
	public double dug;
	/**
	 * Whether the skis have broken through the crust that they are on, of Microvoxel's deep snow, and are down in the
	 * powder under it: see {@link Crust}. False off crust.
	 */
	public boolean broken;
	/** Whether they broke through it in this tick, left for the client hook. */
	public boolean cracked;
	/**
	 * What sort of Microvoxel's deep snow the skis are on, as {@link DeepSnow#kind} numbers them: crust while it is
	 * taken to be, see {@link Crust#LINGER}; {@link DeepSnow#NONE} in the air or off it.
	 */
	public int cover;
	/** How many ticks more the snow is taken to be crust, after the skis are off it: see {@link Crust#LINGER}. */
	private int crusted;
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
	/**
	 * Which side of where a board goes its rider's chest is to: 1 for the right, which is how they set off, the
	 * left foot leading, and -1 for the left, which is the same board ridden the other way about. It is turned
	 * about by coming down with the tail leading and by nothing else: see {@link Physics#tailFirst}.
	 */
	public int chest = 1;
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
	 * the ground turning: see {@link Tricks#throwOver}.
	 */
	public float readyWeight, readySide, readyYaw;
	/** Client-selected body rate limit, as a share of the original maximum including a tuck. */
	public float airRateScale = 1;
	/** Whether ground too steep for the heightfield is ridden as a wall: see {@link Wall}. Set by the client that moves the skier. */
	public boolean walls = true;
	/** Whether the radio supplies movement this tick, with tucking controlled by high throttle. */
	public boolean radioControlled;
	/** Whether the skier lets their legs up slowly, having bent them for a jump, and so does not make it. Set as {@link #weight} is. */
	public boolean eased;
	/**
	 * How far the skis are turned in when the skier brakes, and so how hard they do, from 0 to 1; and how far a
	 * board is put across, which is the same to it. Set as {@link #weight} is.
	 */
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
	private int toldChest = 1;
	@Nullable
	private Grab toldGrab;
	/**
	 * What was landed this tick: the turns head over heels, forwards if positive; the turns over sideways, to
	 * the right if positive; how far round the skis were turned, in degrees and to the nearest half turn, to the
	 * right if positive; whether that was done leaning well over, forwards if 1 and any other way if -1; and
	 * which way about a board was ridden into it, as {@link #chest} was then, which on skis is neither and 0.
	 */
	public int landed, rolled, spun, corked, rode;
	/** Whether it was not the skis that landed. */
	public boolean crashed;
	/** What caused a crash or stumble in this tick, for action-bar feedback. */
	public Penalties.CrashCause crashCause = Penalties.CrashCause.NONE;
	/** Current multi-tick wipeout state machine phase. */
	public CrashPhase crashPhase = CrashPhase.NONE;
	/** Ticks elapsed in the current crash phase, and the max ticks before automatic arrest in {@link CrashPhase#TUMBLE}. */
	public int crashTicks, crashMaxTicks;
	/** Roll/lean direction during a crash: 1 for right, -1 for left. */
	public float crashDir = 1;
	/** Normalized severity of the active crash (0.4 to 1.0). */
	public float crashSeverity;
	/** Pending client-to-server impact notifications queued by {@link Physics} / {@link Wall} and sent by {@code RiderClient}. */
	@Nullable
	public PendingImpact pendingLanding, pendingWall;
	/** How the skis came down this tick, if it was they that did and from a flight: see {@link Landing}. */
	@Nullable
	public Landing landing;
	/** For how many ticks the flight that ended this tick had lasted. */
	public int flown;
	/** The grab that was held long enough to count in the flight that ended this tick, if there was one. */
	@Nullable
	public Grab grabbed;
	/** How hard the landing of this tick shook the skier, who did not make it cleanly: from 0 to 1, to the right if more than none. */
	public float shaken;
	/** Whether the key to grab by is held. Set as {@link #weight} is. */
	public boolean grabbing;
	/** The grab that a skier in the air has hold of now: worked out by the physics, or told of one seen. */
	@Nullable
	public Grab grab;

	// What the physics keeps.

	/** Whether {@link Physics} moved the player this tick, and whether it did the tick before. */
	boolean ran;
	boolean running;
	/** Whether the skier is pressed to the ground, as opposed to merely near enough to it to keep an edge in. */
	public boolean contact;
	/** What the ground last stood on was. */
	public Surface surface = Surface.SNOW;
	/** The height of the skier over smoothed ground: what the eye should see, where the feet go by blocks. */
	public double height;
	/** The height of the smoothed ground under the skier, or NaN if there is none near. */
	public double ground = Double.NaN;
	/** Vertical speed: that of following the ground, or of flying. */
	public double climb;
	/** The vertical speed last given to the entity, to tell a jump by. */
	double sentClimb;
	/** The rise of the ground per block, smoothed over time. */
	public double gradX, gradZ;
	/** The height that the skier last came down from at speed, and the lowest that they have been since. */
	double from, low;
	/** Highest mechanical head ({@code height + kinetic / SLIDE}) in the current run, capping stored climb repayment. */
	double peak;
	/** What the snow took of the speed that hills gave, kept to be had back, as energy: see {@link Forces#REAL}. */
	public double store;
	/** Energy banked into and spent out of {@link #store} in this tick, for client feedback. */
	public double storeGained, storePaid;
	/** How much of the tick to come the poles are in the ground and pushed on, from 0 to 1. */
	double planted;
	/** How far down the skier has gone for a jump, from 0 to 1, with the key for it held. */
	double gather;
	/** For how many ticks the skier has been in the air, and whether it was a jump that took them there. */
	int aloft;
	/** For how many ticks {@link #grab} has been held, and the one of this flight that was held the longest, if long enough to count, and for how long. */
	int grabTicks;
	@Nullable
	Grab best;
	int bestTicks;
	boolean sprung;
	/** For how many ticks a skier in the air has been coming down, which is how much the air holds them up: see {@link Physics#lift}. */
	int falling;
	/** The furthest from upright that the skier has been in this flight, in degrees: more than none if that was mostly forwards, less if not. */
	float askew;
	/**
	 * How far the rider of a board that was turned about has yet to turn their eyes to where it goes now, in
	 * degrees to the right; how far they had to in all, and for how many ticks they have been at it.
	 */
	float lookRound, lookWhole;
	int lookTicks;
	/**
	 * Whether the skier is on a wall, which is ridden as {@link Wall} has it: where the skis are on it, which
	 * way it faces, and which way along it they point; and how hard it pushed back in the last tick, as a speed,
	 * which is the weight that is on them. And for how many ticks they have been on it.
	 */
	boolean wall;
	final Vector3d wallAt = new Vector3d(), wallNormal = new Vector3d(0, 1, 0), wallForward = new Vector3d(0, 0, 1);
	double press;
	int wallOn;
	/** Whether the skier flew off a wall and has not come down since, and which way it faced: they may come down on it again. */
	boolean wallLeft;
	final Vector3d leftNormal = new Vector3d(0, 1, 0);
	/** How far they turned them in a tick of theirs, and which tick that was. */
	private float lookedBy;
	private int lookedIn;

	/** What is drawn of the skier: allocated only on the client so dedicated server players carry no animation rig. */
	@Nullable
	public Shown shown;
	/** How the skier is turned, as of this tick and the one before, for what is drawn to turn between. */
	final Quaternionf shownAttitude = new Quaternionf(), shownAttitudeO = new Quaternionf();
	private float shownHeading, shownHeadingO;
	private float shownLevelYaw, shownLevelYawO;
	/** Where in a stroke of the poles the arms are, and how far they are into stroking, as of this tick and the one before. */
	private float stroke, strokeO;
	private float drive, driveO;

	private boolean seen;
	private double lastX, lastY, lastZ, earlierClimb;
	double lastClimb;
	/** The speed of late and of longer, of a skier seen from outside, and for how many ticks more they count as keeping it up. */
	private double pace, trend;
	private int kept;
	boolean wasAirborne, wasDrifting;
	private final double[] pastX = new double[HISTORY], pastZ = new double[HISTORY];
	private final double[] pastDown = new double[HISTORY], pastHoriz = new double[HISTORY];
	private float recentFallDistance;
	private CrashPhase toldCrashPhase = CrashPhase.NONE;
	private float toldCrashDir = 1;
	private int fallHandledUntil = -1, lastLandingImpactTick = -10, lastWallImpactTick = -10;

	public RiderState() {
		this(true);
	}

	public RiderState(boolean client) {
		this.shown = client ? new Shown() : null;
	}

	/** Lazily ensures the client animation rig exists when accessed on the client side. */
	public Shown shown() {
		Shown s = shown;
		if (s == null) {
			shown = s = new Shown();
		}
		return s;
	}

	/** Whether the skier rides a wall, as the client that moves them has it. */
	public boolean onWall() {
		return wall && running;
	}

	/** Whether a skier seen from outside is stood out of something steep, as on a wall: they are said to be on the ground then, and are not to be put on it. */
	private boolean toldSteep() {
		return attitudeTold && Attitude.tilt(toldAttitude) > 40;
	}

	public static RiderState of(Player player) {
		return ((RiderHolder) player).ski$state();
	}

	/** Takes note of what a player stands on, and says what that is: what they last stood on, if it is their own feet now. */
	Gear wear(Player player) {
		Gear worn = Gear.of(player);
		return worn == null ? gear : (gear = worn);
	}

	/** Whether a player is in a state to ski at all. */
	public static boolean able(Player player) {
		return GearItem.wornBy(player) && player.isAlive() && !player.isSpectator() && !player.getAbilities().flying && !player.isPassenger()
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
				pastDown[i] = 0;
				pastHoriz[i] = 0;
			}
			recentFallDistance = 0;
			resetCrash();
		}
		boolean physics = ran;
		running = ran;
		ran = false;
		wear(player);
		if (physics) {
			face(player);
		} else {
			speed = Math.sqrt(dx * dx + dz * dz);
			floats = speed >= gear.skim;
			airborne = !player.onGround();
			slide = 0;
			grab = airborne ? toldGrab : null;
			if (skiing && !moved && player.level().isClientSide) {
				if (attitudeTold && toldChest != chest) {
					// They came down tail first, which is no turning of the board: it is its other end that leads.
					turnAbout(player);
				}
				// Nobody says which way their skis point. They turn after the eyes, as the physics has them do, and
				// what the skier is then seen to go across them is a slide. A board is put across to stop, wherever
				// its rider looks: but how they stand is told, and it is on the board that they stand.
				turn = gear.across && attitudeTold && !airborne ? Mth.wrapDegrees(Attitude.heading(toldAttitude, heading) - heading)
						: Physics.turn(player.getYRot() - heading, airborne);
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
				attitude.set(Attitude.upright(heading));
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
				Terrain.Fit fit = Terrain.fit(player.level(), x, y, z, floats);
				ground = fit.valid() ? fit.height() : Double.NaN;
				if (fit.valid()) {
					gradX += (fit.gradX() - gradX) * 0.5;
					gradZ += (fit.gradZ() - gradZ) * 0.5;
				} else {
					gradX *= 0.5;
					gradZ *= 0.5;
				}
				if (!airborne && !toldSteep()) {
					climb = gradX * dx + gradZ * dz;
					height = fit.valid() ? fit.height() : y;
					if (wasAirborne) {
						impact = (float) Math.max(0, (climb - lastClimb) / Math.sqrt(1 + gradX * gradX + gradZ * gradZ));
					}
					// Nobody says whether they are pushing. Whoever keeps up a speed that poles could have given them, on
					// ground that is not giving it to them, is taken to be.
					Surface on = Terrain.surface(player);
					poling = gear.poles && !tucking && kept > 0 && pace > 0.03 && climb > -0.1 * speed && pace < (on.stroke > 0 ? Physics.POLE_SPEED : on.push + 0.02);
				}
			}
		}

		loosed = drifting && !wasDrifting;
		wasDrifting = drifting;

		if (!able(player)) {
			skiing = false;
			attitudeTold = false;
			attitude.set(Attitude.upright(heading));
			resetCrash();
		} else if (player.onGround() && !(physics ? wall : toldSteep())) {
			if (Terrain.surface(player).skiable()) {
				skiing = true;
			} else if (speed < 0.08) {
				// Off anything that slides the skis grind to a halt, and then it is back to walking.
				skiing = false;
				resetCrash();
			}
		}
		if (!physics) {
			if (skiing && attitudeTold) {
				crashPhase = toldCrashPhase;
				crashDir = toldCrashDir;
			} else {
				resetCrash();
			}
		}
		// Nobody is held up on water who does not ski.
		floats &= skiing;

		snow(player, x, y, z, moved);

		pole();

		rememberAttitude(moved);

		if (player.level().isClientSide) {
			hit = impact;
			Shown s = shown();
			s.tick(this, player, y, moved, gradX * dx + gradZ * dz);
			if (clientHook != null && (skiing || s.amount > 0)) {
				clientHook.accept(player, this);
			}
		}
		impact = 0;
		cracked = false;
		landed = rolled = spun = corked = rode = 0;
		crashed = false;
		crashCause = Penalties.CrashCause.NONE;
		landing = null;
		flown = 0;
		grabbed = null;
		shaken = 0;
		pendingLanding = null;
		pendingWall = null;

		System.arraycopy(pastX, 0, pastX, 1, HISTORY - 1);
		System.arraycopy(pastZ, 0, pastZ, 1, HISTORY - 1);
		System.arraycopy(pastDown, 0, pastDown, 1, HISTORY - 1);
		System.arraycopy(pastHoriz, 0, pastHoriz, 1, HISTORY - 1);
		pastX[0] = x;
		pastZ[0] = z;
		pastDown[0] = Math.max(0.0, -dy);
		pastHoriz[0] = Math.sqrt(dx * dx + dz * dz);
		recentFallDistance = player.fallDistance > 0 ? Math.max(recentFallDistance, player.fallDistance) : recentFallDistance * 0.85F;
		lastX = x;
		lastY = y;
		lastZ = z;
		earlierClimb = lastClimb;
		lastClimb = climb;
		wasAirborne = airborne;
		seen = true;
	}

	/** On landing the skis face where the body does. Rebase the mouse without changing the world attitude. */
	public void landFacing(Player player) {
		float next = Attitude.heading(attitude, heading), change = next - heading;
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

	/**
	 * Has the other end of a board for the one that leads, with nothing of its rider moved by it: where it
	 * points is turned half way round, and their chest is to the other side of that. All that is kept of them
	 * by where the board points is turned about with it, and what is drawn between this tick and the last.
	 */
	/** Puts down that a player's eyes were turned so far to the right in this tick of theirs, for it to be drawn as done in the course of it. */
	void looked(Player player, float by) {
		lookedBy = by;
		lookedIn = player.tickCount;
	}

	/**
	 * How far to the right of where a player is seen to look they look already, in degrees. The game draws its
	 * own player looking where they look now and not on the way there from where they looked a tick ago, since
	 * it is the mouse that turns them and that is read more often than a tick: so that eyes which are turned
	 * tick by tick would be seen to jump, were they not held back by this much.
	 */
	public float lookAhead(Player player, float partialTick) {
		return lookedIn == player.tickCount ? lookedBy * (1 - partialTick) : 0;
	}

	/**
	 * Which way the rider of a board sees themselves lean who leans to the right of where it goes: to their
	 * right if this is 1, as one does who looks that way, and to their left if it is -1, as one does whose board
	 * was just turned about under them. It comes round with their eyes.
	 */
	public float lookAlong(Player player, float partialTick) {
		float left = lookRound + lookAhead(player, partialTick);
		return left == 0 || lookWhole == 0 ? 1 : Mth.cos(Mth.PI * Mth.clamp(left / lookWhole, 0, 1));
	}

	void turnAbout(Player player) {
		player.yBodyRotO += 180;
		turnAbout();
	}

	void turnAbout() {
		chest = -chest;
		heading += 180;
		shownHeading += 180;
		shownHeadingO += 180;
		attitude.rotateY(Mth.PI);
		shownAttitude.rotateY(Mth.PI);
		shownAttitudeO.rotateY(Mth.PI);
		held = -held;
		slide = -slide;
		if (shown != null) {
			shown.turnAbout();
		}
	}

	/** @param switched whether they ride a board with their chest to the left of where it goes: see {@link #chest} */
	public void acceptAttitude(Quaternionfc rotation, boolean switched) {
		acceptAttitude(rotation, switched, null, 0);
	}

	/** @param grab what they have hold of, in the air */
	public void acceptAttitude(Quaternionfc rotation, boolean switched, @Nullable Grab grab) {
		acceptAttitude(rotation, switched, grab, 0);
	}

	/** Accepts attitude and encoded crash state from the network for remote players. */
	public void acceptAttitude(Quaternionfc rotation, boolean switched, @Nullable Grab grab, int crashCode) {
		toldAttitude.set(Attitude.normalized(rotation.x(), rotation.y(), rotation.z(), rotation.w()));
		toldChest = switched ? -1 : 1;
		toldGrab = grab;
		toldCrashPhase = decodeCrashPhase(crashCode);
		toldCrashDir = decodeCrashDir(crashCode);
		attitudeTold = true;
	}

	/** Accepts attitude and crash state on the server so stow locks and fallback damage reflect active crashes. */
	public void acceptServerAttitude(Quaternionfc rotation, boolean switched, @Nullable Grab grab, int crashCode) {
		acceptAttitude(rotation, switched, grab, crashCode);
		crashPhase = toldCrashPhase;
		crashDir = toldCrashDir;
	}

	/** Whether the skier is currently tumbling or getting up from a crash (forbids stowing skis). */
	public boolean isCrashing() {
		return crashPhase == CrashPhase.TUMBLE || crashPhase == CrashPhase.GETUP;
	}

	/** Whether the skier just stood up and still has reduced edge grip / jump power. */
	public boolean inRecovery() {
		return crashPhase == CrashPhase.RECOVER;
	}

	/** Encodes {@link #crashPhase} and {@link #crashDir} into a 3-bit code (0..5). */
	public int crashCode() {
		return switch (crashPhase) {
			case NONE -> 0;
			case TUMBLE -> crashDir < 0 ? 1 : 2;
			case GETUP -> crashDir < 0 ? 3 : 4;
			case RECOVER -> 5;
		};
	}

	private static CrashPhase decodeCrashPhase(int code) {
		return switch (code) {
			case 1, 2 -> CrashPhase.TUMBLE;
			case 3, 4 -> CrashPhase.GETUP;
			case 5 -> CrashPhase.RECOVER;
			default -> CrashPhase.NONE;
		};
	}

	private static float decodeCrashDir(int code) {
		return (code == 1 || code == 3) ? -1F : 1F;
	}

	/** Enters the multi-tick wipeout state machine. */
	public void startCrash(Penalties.CrashCause cause, float severity, float dir, Penalties.SurfaceProfile profile) {
		crashPhase = CrashPhase.TUMBLE;
		crashCause = cause;
		crashTicks = 0;
		crashSeverity = Mth.clamp(severity, 0.4F, 1.0F);
		crashDir = dir >= 0 ? 1F : -1F;
		int base = Math.round(Mth.lerp(crashSeverity, 35F, 55F));
		if (profile.tumbleFriction() < 0.01) {
			crashMaxTicks = 60;
		} else if (profile.tumbleFriction() > 0.035) {
			crashMaxTicks = Math.max(35, Math.round(base * 0.78F));
		} else {
			crashMaxTicks = Mth.clamp(base, 35, 60);
		}
		gather = 0;
		grab = best = null;
		grabTicks = bestTicks = 0;
		wall = wallLeft = false;
		store = 0;
	}

	/** Clears any active crash state (e.g. entering water, dying, teleporting, or unequipping gear). */
	public void resetCrash() {
		crashPhase = CrashPhase.NONE;
		crashCause = Penalties.CrashCause.NONE;
		crashTicks = crashMaxTicks = 0;
		crashSeverity = 0F;
		toldCrashPhase = CrashPhase.NONE;
	}

	public void markFallHandled(int tick) {
		fallHandledUntil = tick + 2;
	}

	public boolean canAcceptLandingImpact(int tick) {
		if (tick - lastLandingImpactTick < 4) {
			return false;
		}
		lastLandingImpactTick = tick;
		return true;
	}

	public boolean canAcceptWallImpact(int tick) {
		if (tick - lastWallImpactTick < 6) {
			return false;
		}
		lastWallImpactTick = tick;
		return true;
	}

	public double maxObservedDownSpeed() {
		double max = Math.max(0.0, -Math.min(lastClimb, earlierClimb));
		for (double v : pastDown) {
			if (v > max) max = v;
		}
		return max;
	}

	public double maxObservedHorizSpeed() {
		double max = speed;
		for (double v : pastHoriz) {
			if (v > max) max = v;
		}
		return max;
	}

	public float recentFallDistance() {
		return recentFallDistance;
	}

	/** Keep the previous world attitude across landings; wrapping counters must never change interpolation. */
	public void rememberAttitude(boolean reset) {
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

	/**
	 * The deep snow of Microvoxel, if it is there: how far down in the powder the skis are, and how deep the trench
	 * is that they leave in it, which is only drawn: nothing of the world is changed for it. On crust they are held
	 * up until they break through it, see {@link Crust}; wind slab has no powder, and holds them up as snow does.
	 */
	private void snow(Player player, double x, double y, double z, boolean moved) {
		Level level = player.level();
		double target = 0, deep = 0;
		boolean crust = false;
		// Not only when slow enough not to float: that is fast enough to be held up by water, which is most of the way
		// down any hill, and there is no powder on water to be held up by.
		if (skiing && !airborne) {
			double fresh = DeepSnow.fresh(level, x, y, z);
			// On the server the speed is of where the player's game says they are, which comes a tick late or two at
			// once: what it has been of late goes more evenly.
			double going = level.isClientSide ? speed : pace;
			int kind = DeepSnow.kind(level, x, y, z);
			if (kind == DeepSnow.CRUST) {
				if (crusted == 0 && !moved) {
					// Come on to it from powder deeper than its skin, the skis are under it.
					broken = sunk > Crust.UNDER;
				}
				crusted = Crust.LINGER;
			} else if (crusted > 0 && kind == DeepSnow.POWDER) {
				crusted--;
			} else {
				crusted = 0;
			}
			crust = crusted > 0;
			cover = crust ? DeepSnow.CRUST : kind;
			if (crust) {
				boolean loaded = braking || drifting;
				if (!broken && Crust.breaks(held, loaded, impact, going, gear.spread)) {
					broken = cracked = true;
				} else if (broken && Crust.surfaces(fresh, held, loaded, going, gear.spread)) {
					broken = false;
				}
				target = Crust.sink(fresh, going, gear.spread, broken);
				deep = Crust.trench(fresh, speed, gear.spread, broken);
			} else {
				target = Powder.sink(fresh, going, gear.spread);
				deep = Powder.trench(fresh, speed, gear.spread);
			}
		} else {
			cover = DeepSnow.NONE;
			if (!skiing) crusted = 0;
		}
		if (!crust) broken = false;
		sunk = moved ? target : Powder.settle(sunk, target);
		dug = moved ? deep : Powder.settle(dug, deep);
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
	 * The fall that a skier should be hurt for, having come down {@code distance}: uses the unified
	 * {@link Penalties} formula as a server fallback when no {@code ImpactPayload} handled the landing.
	 */
	public float fallDistance(Player player, float distance) {
		if (distance <= 0 || player.tickCount <= fallHandledUntil) {
			return 0;
		}
		if (!GearItem.wornBy(player) || !seen) {
			return distance;
		}
		Surface on = Terrain.surface(player);
		if (on.fluid()) {
			// Water is soft to whoever is on top of it as it is to whoever is in it, and lava too.
			return 0;
		}
		double into;
		if (!on.skiable()) {
			float reduced = wallFall(player, distance);
			into = Math.sqrt(2 * Forces.GRAVITY * Math.max(0, reduced));
		} else {
			Terrain.Fit fit = Terrain.fit(player.level(), player.getX(), player.getY(), player.getZ(), false);
			if (!fit.valid()) {
				into = Math.sqrt(2 * Forces.GRAVITY * distance);
			} else {
				double vx = (player.getX() - pastX[HISTORY - 1]) / HISTORY, vz = (player.getZ() - pastZ[HISTORY - 1]) / HISTORY;
				double vy = -Math.min(Math.sqrt(2 * Forces.GRAVITY * distance), Math.max(0, -Math.min(lastClimb, earlierClimb)) + 1.5 * Forces.GRAVITY);
				into = -(vy - fit.gradX() * vx - fit.gradZ() * vz) / Math.sqrt(1 + fit.gradX() * fit.gradX() + fit.gradZ() * fit.gradZ());
			}
		}
		if (into <= 0) {
			return 0;
		}
		double fresh = DeepSnow.fresh(player.level(), player.getX(), player.getY(), player.getZ());
		int kind = DeepSnow.kind(player.level(), player.getX(), player.getY(), player.getZ());
		Penalties.SurfaceProfile profile = Penalties.surfaceProfile(on, fresh, kind, broken);
		float tilt = attitudeTold ? Attitude.tilt(toldAttitude) : 0F;
		Penalties.Grade grade;
		if (tilt > Penalties.UPRIGHT_LIMIT + profile.tiltBonus() || into > Penalties.CRASH_INTO * profile.impactForgive()) {
			grade = Penalties.Grade.CRASH;
		} else if (into >= Penalties.BACKSEAT_INTO * profile.impactForgive()) {
			grade = Penalties.Grade.BACKSEAT;
		} else if (tilt > Penalties.CLEAN_TILT || into >= Penalties.SKETCHY_INTO * profile.impactForgive()) {
			grade = Penalties.Grade.SKETCHY;
		} else {
			grade = Penalties.Grade.CLEAN;
		}
		float damage = Penalties.landingDamage(into, grade, tilt > Penalties.HEAD_FIRST_TILT, profile);
		return damage > 0F ? damage + 3.0F : 0F;
	}

	/** As {@link #fallDistance}, for one who came down on a wall: only what went into it counts, if it was the skis that did and they slide on it. */
	private float wallFall(Player player, float distance) {
		Vector3f up = attitude.transform(new Vector3f(0, 1, 0));
		Vector3d skis = new Vector3d(player.getX() - up.x * 0.9, player.getY() + 0.9 - up.y * 0.9, player.getZ() - up.z * 0.9);
		WallSurface.Patch patch = WallSurface.fit(player.level(), skis, new Vector3d(up.x, up.y, up.z));
		if (!patch.valid() || patch.normal().y() > Wall.FLAT || patch.near() > Wall.SUPPORT || !Wall.surface(player.level(), skis, patch.normal()).skiable()) {
			return distance;
		}
		double vx = (player.getX() - pastX[HISTORY - 1]) / HISTORY, vz = (player.getZ() - pastZ[HISTORY - 1]) / HISTORY;
		double vy = -Math.min(Math.sqrt(2 * Forces.GRAVITY * distance), Math.max(0, -Math.min(lastClimb, earlierClimb)) + 1.5 * Forces.GRAVITY);
		double into = -(vx * patch.normal().x() + vy * patch.normal().y() + vz * patch.normal().z());
		return into <= 0 ? 0 : (float) Math.min(distance, into * into / (2 * Forces.GRAVITY));
	}

	// For drawing, at a point between the last tick and this.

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

	/** Body-to-world attitude interpolated along the shortest quaternion arc. Returns a copy. */
	public Quaternionf attitude(float partialTick) {
		return new Quaternionf(shownAttitudeO).slerp(shownAttitude, Mth.clamp(partialTick, 0, 1)).normalize();
	}

	public boolean turning(float partialTick) {
		return Math.abs(Attitude.viewRotation(attitude(partialTick), heading(partialTick)).w) < 0.999999F;
	}

	/** The horizontal mouse heading used as the baseline for the eyes, before the body's rotation. */
	public float heading(float partialTick) {
		return Mth.lerp(Mth.clamp(partialTick, 0, 1), shownHeadingO, shownHeading);
	}

	/** A level view preserves the previous horizontal yaw controls while omitting the body's pitch and roll. */
	public Quaternionf viewRotation(float partialTick, boolean level) {
		return level ? Attitude.upright(Mth.lerp(Mth.clamp(partialTick, 0, 1), shownLevelYawO, shownLevelYaw))
				: Attitude.viewRotation(attitude(partialTick), heading(partialTick));
	}

	/** How much the ground under the skier rises over so far each way, as the physics has its slope: for the client that moves them. */
	public double rise(double dx, double dz) {
		return gradX * dx + gradZ * dz;
	}

	/** How skis came down that were down on themselves: see {@link Tricks#landing}. */
	public enum Landing {
		/** Upright on them, and with nothing in hand. */
		CLEAN,
		/** Over some way, or still with hold of them: the skier rocks, and loses some speed. */
		SKETCHY,
		/** Sat back against where they go, over the tails: more of the speed goes than for being only over. */
		BACKSEAT
	}

	/** Phases of the multi-tick wipeout and recovery state machine. */
	public enum CrashPhase {
		NONE, TUMBLE, GETUP, RECOVER
	}

	/** Queued landing or wall-collision impact to be sent to the server by the client hook. */
	public record PendingImpact(byte kind, float normalSpeed, float tiltDeg, byte grade, byte flags, float dirX, float dirZ) {
		public static final byte KIND_LANDING = 0, KIND_WALL = 1;
		public static final byte FLAG_HEAD_FIRST = 1, FLAG_EDGE_CATCH = 2;
	}
}
