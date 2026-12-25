package dev.ski.core.route;

import dev.ski.core.math.Maths;
import org.jetbrains.annotations.Nullable;

/**
 * Pure state machine governing route tracking, drift tolerance, local rejoin hysteresis, and abandonment.
 * Keeps skiers on a steady corridor during wide carving turns instead of replanning on minor lateral drift.
 */
public final class RouteTracker {
	/** Window around the last matched index when tracking normal progress, plus fallback threshold for big cuts/jumps. */
	public static final int TRACK_BACK = 8, TRACK_AHEAD = 120;
	public static final double TRACK_WIDE_OFF = 20.0;

	/** Base lateral tolerance (blocks) within which normal skiing/carving never triggers replanning. */
	public static final double CORRIDOR_FREE = 18.0;
	/** Maximum speed-scaled lateral tolerance (blocks) during fast carving. */
	public static final double CORRIDOR_MAX = 28.0;
	/** Lateral drift (blocks) beyond which a rejoin starts without waiting for {@link #STRAY_HOLD}. */
	public static final double REJOIN_IMMEDIATE = 42.0;
	/** Consecutive grounded ticks outside tolerance before starting a local rejoin. */
	public static final int STRAY_HOLD = 24;

	/** Sustained drift distance (blocks) before abandoning a free/destination plan vs a user-chosen recommended route. */
	public static final double ABANDON_FREE = 84.0;
	public static final double ABANDON_LOCKED = 120.0;
	/** Consecutive grounded ticks beyond abandon distance before unlocking the current plan. */
	public static final int ABANDON_HOLD = 40;
	/** Consecutive failed rejoin/extend attempts while off-route before abandoning the current plan. */
	public static final int LOST_LIMIT = 3;

	/** How many already-seen points ahead of the skier remain locked when extending the route forward. */
	public static final int LOCK_AHEAD = 28;
	/** How many points from the end of observed terrain to start an anchor-locked continuation. */
	public static final int RUNNING_OUT = 48;
	/** Minimum ticks between kept local searches. */
	public static final int AGAIN = 25;

	public enum Action {
		NONE,
		ABANDON,
		REJOIN,
		EXTEND
	}

	public int at;
	public double off;
	public int strayTicks;
	public int abandonTicks;
	public int lostStreak;
	private double prevOff;

	public void reset() {
		at = 0;
		off = 0;
		prevOff = 0;
		strayTicks = 0;
		abandonTicks = 0;
		lostStreak = 0;
	}

	/** Lateral corridor tolerance in blocks, widening smoothly at higher skiing speeds. */
	public static double tolerance(double speed) {
		return Maths.clamp(CORRIDOR_FREE + Math.max(0, speed - 0.5) * 6.0, CORRIDOR_FREE, CORRIDOR_MAX);
	}

	/** Aligns {@link #at} and {@link #off} immediately after adopting a newly computed route. */
	public void align(@Nullable Route route, double x, double z, int hintIndex) {
		if (route == null || route.size == 0) {
			at = 0;
			off = 0;
			prevOff = 0;
			return;
		}
		at = route.track(x, z, hintIndex, TRACK_BACK, TRACK_AHEAD, TRACK_WIDE_OFF);
		off = Math.hypot(route.x[at] - x, route.z[at] - z);
		prevOff = off;
	}

	/** Updates tracked index and drift hysteresis timers for one tick, returning whether a recovery/abandon action is due. */
	public Action tick(@Nullable Route route, double x, double z, double speed, boolean grounded, boolean crashing, boolean lockedPlan) {
		if (route == null || route.size == 0) {
			at = 0;
			off = 0;
			prevOff = 0;
			return Action.NONE;
		}
		prevOff = off;
		at = route.track(x, z, at, TRACK_BACK, TRACK_AHEAD, TRACK_WIDE_OFF);
		off = Math.hypot(route.x[at] - x, route.z[at] - z);

		if (!grounded || crashing) {
			return Action.NONE;
		}
		double tol = tolerance(speed);
		double abandonDist = lockedPlan ? ABANDON_LOCKED : ABANDON_FREE;
		boolean recovering = prevOff > 0 && off < prevOff - 0.2;

		if (off > tol) {
			if (!recovering || off > REJOIN_IMMEDIATE) {
				strayTicks++;
			} else {
				strayTicks = Math.max(0, strayTicks - 1);
			}
		} else {
			if (strayTicks > 0) {
				lostStreak = 0;
			}
			strayTicks = 0;
			abandonTicks = 0;
		}

		if (off > abandonDist && !recovering) {
			abandonTicks++;
		} else if (off <= abandonDist * 0.85) {
			abandonTicks = 0;
		}

		if (abandonTicks >= ABANDON_HOLD || (lostStreak >= LOST_LIMIT && off > tol)) {
			return Action.ABANDON;
		}
		if (strayTicks >= STRAY_HOLD || off > REJOIN_IMMEDIATE) {
			return Action.REJOIN;
		}
		return Action.NONE;
	}

	/** Whether a completed rejoin search is now obsolete because the skier already carved back into the corridor. */
	public boolean backInCorridor(double speed) {
		return off <= tolerance(speed) * 0.85;
	}

	/** Clears drift/failure counters after a successful rejoin or abandonment. */
	public void clearDrift() {
		strayTicks = 0;
		abandonTicks = 0;
		lostStreak = 0;
	}

	/** Records one failed attempt to join/extend the active route or plan. */
	public void noteFailure() {
		lostStreak++;
	}

	/** Computes the forward anchor index on {@code route} to lock when extending observed terrain, or -1 if too short to lock. */
	public int anchorForExtend(Route route) {
		int seenLimit = Math.min(route.seen, route.size) - 1;
		if (seenLimit <= at + 10) {
			return -1;
		}
		int lockEnd = Math.min(seenLimit - 2, at + LOCK_AHEAD);
		return lockEnd > at + 4 ? lockEnd : -1;
	}
}
