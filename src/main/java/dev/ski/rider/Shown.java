package dev.ski.rider;

import dev.ski.compat.microvoxel.DeepSnow;
import dev.ski.core.rider.Forces;
import dev.ski.core.terrain.Surface;
import dev.ski.terrain.Terrain;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/**
 * What is drawn of a skier, by the client that sees them: smoothed from tick to tick out of what their
 * {@link RiderState} has them do, with the values of the tick before to interpolate from.
 */
public final class Shown {
	/**
	 * How far below and above their feet a skier may be shown. The feet stand on the highest block under them,
	 * which on a slope is the next step up, so the smooth ground is mostly below; and they stay on the blocks
	 * for the first and the last of a flight, when the skier is already or still above them.
	 */
	private static final double SINK = 1.25, RISE = 1.6;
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
	/** How far the legs are bent for a jump, in blocks. */
	private static final float GATHERED = 0.18F;
	/** How hard the legs are let go of when the ground drops away from under them, as a speed of the spring that they are. */
	private static final float FLOAT = 0.1F;
	/** A landing harder than this, as a speed into the ground, is more than legs take, and the eyes have the rest of it by this much. */
	private static final float SLAM_FROM = 0.3F, SLAM = 0.5F;
	/** How hard a landing that was as untidy as can be and still on the skis sets them rocking. */
	private static final float WOBBLE = 0.35F;
	/** The slide from which a skier stands as one who slides, and how much more of it has them do so altogether. */
	private static final double SLIDES = 0.03, SLIDING = 0.3;

	// Each with its value of the tick before, to interpolate from.

	float amount, amountO;
	float roll, rollO;
	float pitch, pitchO;
	float tuck, tuckO;
	float brake, brakeO;
	float slid, slidO;
	float air, airO;
	float lead, leadO;
	float sunk, sunkO;
	float skim, skimO;
	float rush, rushO;
	float fall, fallO;
	float dive, diveO;
	float compress, compressO, compressSpeed;
	float slam, slamO, slamSpeed;
	float wobble, wobbleO, wobbleSpeed;
	float crash, crashO;
	float getup, getupO;
	float crashRoll, crashRollO;
	float crashDip, crashDipO;
	float crashPitch, crashPitchO;
	/** How much a hand is on the skis, and which grab it is or last was, to let go of. */
	float grip, gripO;
	@Nullable
	Grab gripped;
	double phase, phaseO;
	/** How high the skier is shown, following the smooth ground over the steps of the blocks. */
	double shown, shownO;
	float stored, storedO;
	float charging, chargingO;
	float carrying, carryingO;
	/** What the body does over the legs, and what it is told of the skier to do it by. */
	final Body body = new Body();
	final Body.Seen told = new Body.Seen();
	final Vector3f turned = new Vector3f(), leant = new Vector3f();

	/**
	 * Moves what is drawn of a skier a tick on.
	 *
	 * @param rise how fast the ground went up under the skier in this tick, as they went over it
	 */
	void tick(RiderState state, Player player, double y, boolean moved, double rise) {
		amountO = amount;
		rollO = roll;
		pitchO = pitch;
		tuckO = tuck;
		brakeO = brake;
		slidO = slid;
		airO = air;
		leadO = lead;
		rushO = rush;
		fallO = fall;
		diveO = dive;
		compressO = compress;
		slamO = slam;
		wobbleO = wobble;
		crashO = crash;
		getupO = getup;
		crashRollO = crashRoll;
		crashDipO = crashDip;
		crashPitchO = crashPitch;
		gripO = grip;
		phaseO = phase;
		shownO = shown;
		sunkO = sunk;
		skimO = skim;
		storedO = stored;
		chargingO = charging;
		carryingO = carrying;

		amount = Mth.approach(amount, state.skiing ? 1 : 0, 0.15F);
		if (amount <= 0 && amountO <= 0) {
			roll = pitch = tuck = brake = slid = air = rush = fall = dive = compress = compressSpeed = slam = slamSpeed = wobble = wobbleSpeed = crash = getup = crashRoll = crashDip = crashPitch = grip = sunk = skim = stored = charging = carrying = 0;
			shown = shownO = y;
			lead = leadO = state.chest;
			body.rest();
			return;
		}
		// Vanilla's walking bob has no business on skis.
		player.bob *= 1 - amount;

		float yaw = state.heading * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);

		// Lean against the edges as hard as they push: tan(lean) = what they take off the speed in a tick / gravity.
		// In a turn that is into it, by the speed and how fast the turn is; in a slide it is away from where the
		// slide goes, whether the skis turn or not; and held across a hill, the skier stands upright.
		float rollTarget = 0;
		if (state.skiing) {
			rollTarget = state.airborne ? Mth.clamp(state.turn * 1.5F, -15, 15) : Mth.clamp((float) Math.atan(state.held / 0.09) * Mth.RAD_TO_DEG, -40, 40);
		}
		roll += (rollTarget - roll) * 0.25F;

		// Nose down with the slope. In the air the skis are held about level, tips up a little on the way up, and
		// laid along the ground as it comes up to meet them: its slope is forgotten when there is none near below.
		// On water the tips are held up out of it.
		Surface on = state.skiing && !state.airborne ? Terrain.surface(player) : Surface.NONE;
		float pitchTarget = 0;
		if (state.skiing) {
			pitchTarget = (float) -Math.atan(state.gradX * headX + state.gradZ * headZ) * Mth.RAD_TO_DEG;
			if (state.airborne) {
				pitchTarget += Mth.clamp((float) -Math.atan2(state.climb, Math.max(state.speed, 0.2)) * Mth.RAD_TO_DEG * 0.25F, -10, 6);
			} else if (on.fluid()) {
				pitchTarget -= PLANING;
			}
		}
		pitch += (Mth.clamp(pitchTarget, -50, 50) - pitch) * 0.3F;

		tuck = Mth.approach(tuck, state.skiing && state.tucking ? 1 : 0, 0.12F);
		// Skis that slide sideways are side by side, however hard they brake: it is one or the other.
		float slides = state.skiing && !state.airborne ? (float) Mth.clamp((Math.abs(state.slide) - SLIDES) / SLIDING, 0, 1) : 0;
		slid += (slides - slid) * 0.3F;
		brake = Mth.approach(brake, state.skiing && state.braking && !state.airborne ? (1 - slides) * Mth.clamp(state.running ? state.plough : 1, 0, 1) : 0, 0.2F);
		air = Mth.approach(air, state.skiing && state.airborne ? 1 : 0, 0.2F);
		// A rider whose board was turned about under them takes as long to open up to its other end as to look there.
		lead = Mth.approach(lead, state.chest, 0.25F);
		skim = Mth.approach(skim, on.fluid() ? 1 : 0, 0.15F);
		float deep = on == Surface.POWDER ? state.gear.sink : on.fluid() ? WASH + SETTLE * (float) Mth.clamp(1 - (state.speed - state.gear.skim) / SETTLING, 0, 1) : 0;
		// Microvoxel's deep snow: down in the powder, at the bottom of the trench that is drawn into it along their track.
		deep = Math.max(deep, (float) Math.max(state.sunk, DeepSnow.drawn(state.dug)));
		sunk += (deep - sunk) * 0.3F;
		rush += ((float) state.speed - rush) * 0.3F;
		// How fast the skier comes down through the air, and how steeply: gone again as soon as the ground has them.
		double down = state.skiing && state.airborne ? Math.max(0, -state.climb) : 0;
		fall += ((float) down - fall) * 0.3F;
		dive += ((float) Math.atan2(down, Math.max(state.speed, 0.2)) * Mth.RAD_TO_DEG - dive) * (state.airborne ? 0.15F : 0.25F);
		// Only the client that moves a skier knows what they have kept.
		stored += ((state.running ? (float) (state.store / Forces.STORE_MOST) : 0) - stored) * 0.3F;
		charging = Mth.approach(charging, state.running && state.storeGained > 1.0E-5 ? 1 : 0, 0.25F);
		carrying = Mth.approach(carrying, state.running && state.storePaid > 1.0E-5 ? 1 : 0, 0.2F);
		if (!state.airborne) {
			phase += state.speed * 2.2;
		}

		// The legs are a spring: they give on landing and where the ground turns upward, then push back. Bent
		// for a jump, they are held down against it, and it is the spring that straightens them.
		float push = state.impact * 0.6F;
		if (!state.airborne && !state.wasAirborne && !moved) {
			push += (float) Mth.clamp(state.climb - state.lastClimb, -0.3, 0.3) * 0.6F;
		}
		if (state.skiing && state.airborne && !state.wasAirborne && !state.sprung && !moved) {
			// The ground went from under them: nothing is on the legs any more, and they reach down for it.
			push -= FLOAT;
		}
		compressSpeed += push;
		compressSpeed -= (compress - (float) state.gather * GATHERED) * 0.22F + compressSpeed * 0.3F;
		compress = Mth.clamp(compress + compressSpeed, -0.12F, 0.4F);
		// What a hard landing has of the eyes that the legs could not take: only the view has it.
		slamSpeed += Math.max(0, state.impact - SLAM_FROM) * SLAM;
		slamSpeed -= slam * 0.3F + slamSpeed * 0.35F;
		slam = Mth.clamp(slam + slamSpeed, -0.1F, 0.5F);
		// A landing that was not clean rocks the skier from side to side a few times before they have it again.
		wobbleSpeed += state.shaken * WOBBLE;
		wobbleSpeed -= wobble * 0.3F + wobbleSpeed * 0.12F;
		wobble = Mth.clamp(wobble + wobbleSpeed, -1, 1);
		// Multi-tick crash smoothing: keeps first-person view gentle while third-person sees the full wipeout.
		boolean tumbling = state.skiing && state.crashPhase == RiderState.CrashPhase.TUMBLE;
		boolean gettingUp = state.skiing && state.crashPhase == RiderState.CrashPhase.GETUP;
		crash = Mth.approach(crash, tumbling ? 1F : 0F, tumbling ? 0.35F : 0.2F);
		getup = Mth.approach(getup, gettingUp ? 1F : 0F, 0.25F);
		crashRoll += ((tumbling ? state.crashDir * 20F : gettingUp ? state.crashDir * 6F : 0F) - crashRoll) * 0.25F;
		crashDip += ((tumbling ? 0.55F : gettingUp ? 0.28F : 0F) - crashDip) * 0.25F;
		crashPitch += ((state.crashed ? 12F : tumbling ? 4F : 0F) - crashPitch) * 0.22F;
		// A hand goes to the skis quickly, and as quickly comes away again.
		if (state.skiing && state.airborne && state.grab != null) {
			gripped = state.grab;
		}
		grip = Mth.approach(grip, state.skiing && state.airborne && state.grab != null ? 1 : 0, 0.3F);

		// The rest of the body goes by what the legs do, and by how it is seen to turn over: see Body.
		if (moved) {
			body.rest();
		}
		told.skiing = state.skiing;
		told.airborne = state.airborne;
		told.roll = roll;
		told.edge = state.airborne ? 0 : rollTarget;
		told.turn = state.turn;
		told.speed = state.speed;
		told.slide = state.slide;
		told.climb = state.climb;
		told.rise = rise;
		told.clear = state.height - state.ground;
		told.compress = compress;
		told.gather = (float) state.gather;
		told.sprung = state.sprung;
		told.readyOver = state.readyWeight;
		told.readySide = state.readySide;
		told.readyRound = state.readyYaw;
		Attitude.turned(state.shownAttitudeO, state.shownAttitude, turned);
		told.pitching = turned.x;
		told.rolling = turned.y;
		told.yawing = turned.z;
		Attitude.lean(state.shownAttitudeO, leant);
		told.tiltRight = leant.x;
		told.tiltAhead = leant.y;
		body.tick(told);

		// Follow the smooth height, keeping the motion going between its corrections.
		shown = moved || amountO <= 0 ? state.height : state.height * 0.7 + (shown + state.climb) * 0.3;
		shown = Mth.clamp(shown, y - SINK, y + RISE);
		if (moved || amountO <= 0) {
			shownO = shown;
		}
	}

	/** What is drawn of a board that was turned about under its rider, who now leans the other way on it. */
	void turnAbout() {
		roll = -roll;
		rollO = -rollO;
		pitch = -pitch;
		pitchO = -pitchO;
		body.reverse();
	}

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

	/** Which end of a board its rider is opened up to: as {@link RiderState#chest} is, and on the way from the one to the other after that was turned about. */
	public float lead(float partialTick) {
		return Mth.lerp(partialTick, leadO, lead);
	}

	/** How deep the skier runs in powder snow, or in the top of water, in blocks. */
	public float sunk(float partialTick) {
		return Mth.lerp(partialTick, sunkO, sunk);
	}

	/** How much the skier is one who rides on water or lava, and stands as such, from 0 to 1. */
	public float skim(float partialTick) {
		return Mth.lerp(partialTick, skimO, skim);
	}

	/** How much the skier has kept of what hills gave and snow took, from none to all there can be: see {@link Forces#REAL}. */
	public float stored(float partialTick) {
		return Mth.lerp(partialTick, storedO, stored);
	}

	/** How strongly the skier is banking downhill momentum into their reserve, from 0 to 1. */
	public float charging(float partialTick) {
		return Mth.lerp(partialTick, chargingO, charging);
	}

	/** How strongly the reserve is sustaining the skier's speed across flats, turns, or climbs, from 0 to 1. */
	public float carrying(float partialTick) {
		return Mth.lerp(partialTick, carryingO, carrying);
	}

	/** Smoothed speed. */
	public float rush(float partialTick) {
		return Mth.lerp(partialTick, rushO, rush);
	}

	/** Smoothed speed downward through the air, in blocks per tick: none on the ground, nor on the way up. */
	public float fall(float partialTick) {
		return Mth.lerp(partialTick, fallO, fall);
	}

	/** How steeply the skier comes down through the air, in degrees below level, smoothed. */
	public float dive(float partialTick) {
		return Mth.lerp(partialTick, diveO, dive);
	}

	/** How far the legs are pressed together, in blocks. */
	public float compress(float partialTick) {
		return Mth.lerp(partialTick, compressO, compress);
	}

	/** How far a landing that was not clean has the skier rocking, to the right if more than none: from -1 to 1. */
	public float wobble(float partialTick) {
		return Mth.lerp(partialTick, wobbleO, wobble);
	}

	/** Smoothed tumble state intensity, from 0 to 1. */
	public float crash(float partialTick) {
		return Mth.lerp(partialTick, crashO, crash);
	}

	/** Smoothed get-up phase intensity, from 0 to 1. */
	public float getup(float partialTick) {
		return Mth.lerp(partialTick, getupO, getup);
	}

	/** Gentle bounded first-person camera roll during a crash, in degrees. */
	public float crashRoll(float partialTick) {
		return Mth.lerp(partialTick, crashRollO, crashRoll);
	}

	/** Smooth eye-height sink toward the snow during a crash, in blocks. */
	public float crashDip(float partialTick) {
		return Mth.lerp(partialTick, crashDipO, crashDip);
	}

	/** Mild bounded downward camera nod during a crash, in degrees. */
	public float crashPitch(float partialTick) {
		return Mth.lerp(partialTick, crashPitchO, crashPitch);
	}

	/** How much of the way a hand is to the grab that {@link #gripped} is, from 0 to 1. */
	public float grip(float partialTick) {
		return Mth.lerp(partialTick, gripO, grip);
	}

	/** The grab that the hand goes to or comes away from, if there has been one. */
	@Nullable
	public Grab gripped() {
		return gripped;
	}

	/** How far a landing too hard for the legs takes the eyes down past them, in blocks. */
	public float slam(float partialTick) {
		return Mth.lerp(partialTick, slamO, slam);
	}

	/** What the rest of the body does over the legs. */
	public Body body() {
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
