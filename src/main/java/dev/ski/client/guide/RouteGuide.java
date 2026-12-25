package dev.ski.client.guide;

import dev.ski.client.ClientNetwork;

import dev.ski.core.route.Route;
import dev.ski.core.route.RouteGuidance;
import dev.ski.core.route.RouteTracker;
import dev.ski.route.RemoteSearch;
import dev.ski.route.Search;
import dev.ski.terrain.WorldGround;
import org.jetbrains.annotations.Nullable;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.VertexConsumer;

import dev.ski.client.RiderClient;
import dev.ski.client.config.ClientConfig;
import dev.ski.client.compat.LodTerrain;
import dev.ski.network.PlanTerrainAskPayload;
import dev.ski.network.PlanTerrainPayload;
import dev.ski.network.ProfileAskPayload;
import dev.ski.network.ProfileWayPayload;
import dev.ski.network.WayAskPayload;
import dev.ski.network.WayPayload;
import dev.ski.rider.RiderState;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * The way that a skier asks to be shown, down or to a place that they have picked out on the map: looked for
 * around them, drawn on the ground ahead as arrows in the colours that a piste of that steepness is marked in,
 * and looked for again as they go, since no more of the country is known than is near them. Where it is to go
 * further than that, the server is asked to plan it, and the way through what is near is found to where the
 * plan leaves it.
 */
public final class RouteGuide {
	/** Shows the way down from where the player is, and stops showing it. */
	public static final KeyMapping ROUTE = new KeyMapping("key.ski.route", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R, RiderClient.KEYS);

	/**
	 * For how long in a tick, in nanoseconds, the country is looked at for a way that was asked for, and for
	 * one that is only kept up; which is longer behind an open {@linkplain dev.ski.route.Planner#hurried map}.
	 */
	private static final long ASKED = 8_000_000, KEPT = 2_000_000;
	/** How many points from the end of a route is considered finished. */
	private static final int END = 8;

	/**
	 * How many ticks the first way waits for the server to have planned it, how many it is before a plan that
	 * has not come is given up, and how many there are at the least from asking for one to asking for another.
	 */
	private static final int HELD = 40, GIVEN_UP = 200, ASK_AGAIN = 100;
	/** How far, in blocks, the player is to have gone from where a plan was asked for before another is, in place of one that could not be gone by. */
	private static final double MISLAID = 48;
	/** A place is come to from this far off, in blocks; and one this near the edge of what can be looked at from here is planned for by the server. */
	private static final double COME = 5;
	private static final int EDGE = 8;

	/** There is an arrow to every so many points of the way; to twice as many from this far off, in blocks, and to twice that from as far again. */
	private static final int EVERY = 3;
	private static final double FEWER = 75;
	/** Half the width of an arrow in blocks, how many blocks off make it as wide again, and how many times as wide it gets. */
	private static final double HALF = 0.55, GROWS = 30, GROWN = 8;
	/** An arrow lies flat until it is this many times as wide, and wholly as the way slopes from twice that. */
	private static final double FLAT = 2.5;
	/** No arrow is drawn further off than this, in blocks. */
	private static final double SHOWN = 384;
	/** How far an arrow is off the highest ground under it, and how far it is lifted over what is under its middle at most, for each time as wide that it is. */
	private static final float LIFT = 0.15F, LIFT_MOST = 1.5F;
	/** The corners of an arrow: how far along the way and how far across it, in halves of its width. */
	private static final float[][] ARROW = {{0.6F, 0}, {-0.4F, 1}, {-0.9F, 1}, {0.1F, 0}, {-0.9F, -1}, {-0.4F, -1}};
	/** One side of it and the other, which meet at the point. */
	private static final int[] SIDES = {0, 1, 2, 3, 0, 3, 4, 5};
	/** The side of a square of the line across the end of the way, in halves of the width of an arrow, and how many there are to each side. */
	private static final float SQUARE = 0.5F;
	private static final int SQUARES = 3;
	/** A way that drops less than this for each block along is marked as an easy one, a middling one, and a hard one. */
	private static final float EASY = 0.29F, MIDDLING = 0.55F, HARD = 0.9F;
	/** The colours of those, of one that is harder yet, and of where skis have to be poled along or carried. */
	private static final float[] GREEN = {0.15F, 0.75F, 0.25F}, BLUE = {0.15F, 0.4F, 0.95F}, RED = {0.9F, 0.15F, 0.15F}, BLACK = {0.08F, 0.08F, 0.1F},
			YELLOW = {1, 0.8F, 0.1F}, WHITE = {1, 1, 1};
	private static final float SOLID = 0.85F;
	/** A wave of light runs down the arrows: how far on it is at each point than at the one before and at each tick, in radians, and how light it gets. */
	private static final float WAVE = 0.4F, WAVE_RUNS = 0.2F, WAVE_LIGHT = 0.4F;

	/**
	 * A bend is told of by a board that hangs in the air where it begins, from as many points off as are gone
	 * in this many ticks and from this many at the least, until it is this near; and the board comes to be
	 * seen over this much of that.
	 */
	private static final double BEND_AHEAD = 60, BEND_FAR = 12, BEND_NEAR = 3, BEND_COMES = 0.25;
	/** Half the height of the board in blocks, which gets bigger with distance as an arrow does, and how far over the ground its foot is. */
	private static final double BOARD = 0.6;
	private static final float BOARD_OVER = 2.2F;
	/**
	 * The marks on it are arrows, pointing where the way goes: how big they are, how far apart and how far
	 * from its ends, in halves of its height, and how far in front of it, for each time as big that it is.
	 */
	private static final float MARK = 0.7F, MARK_APART = 0.75F, MARK_IN = 0.3F, MARK_PROUD = 0.03F;
	/** How far an arrow goes from back to point, and how far its middle is from the middle of that, in halves of its width. */
	private static final float ARROW_LONG = 1.5F, ARROW_OFF = 0.15F;
	/** A bend that is tighter than these radii, in blocks, has three marks and two, where another has one. */
	private static final float HAIRPIN = 5, SHARP = 8;
	/** The marks of one that the skier is too fast for flash: how far on that is at each tick, in radians. */
	private static final float FLASH = 0.6F;

	private enum SearchKind {
		INITIAL, EXTEND, REJOIN
	}

	private static Route.Mode routeMode = Route.Mode.BALANCED;
	private static int profileRequest;

	/** Whether a way is shown, whether the one being looked for is the first, and whether the player is to be told of the next that is found. */
	private static boolean on, asked, told;
	/** Whether the way is to a place, and not just down, and where that is. */
	private static boolean there;
	private static double thereX, thereZ;
	/** The way as the server planned it, if it has. */
	@Nullable
	private static Route plan;
	/**
	 * Whether no plan has been had yet, whether there is one that no way has been looked for by, whether the
	 * way being looked for goes by one, whether the last could not be gone by, whether the current plan was
	 * explicitly chosen by the player, and whether the player just abandoned the previous route.
	 */
	private static boolean first = true, fresh, guided, mislaid, lockedPlan, abandoned;
	/** For how many ticks the server has been waited for, or less than nothing if it is not, and how many ticks ago it was last asked. */
	private static int awaited = -1, sinceAsked = ASK_AGAIN;
	/** Where the player was then. */
	private static double askedX, askedZ;
	/** The world that the way is in. */
	@Nullable
	private static Level level;
	@Nullable
	private static Route route;
	@Nullable
	private static Search search;
	private static SearchKind searchKind = SearchKind.INITIAL;
	private static int searchGen, activeSearchGen;
	@Nullable
	private static Route anchorRoute;
	private static int anchorFrom, anchorLockEnd;
	private static RemoteSearch remote;
	private static boolean extendingPlan;
	@Nullable
	private static Route extendingBase;
	private static Route serverPlan;
	private static boolean terrainWaiting;
	private static int terrainRequest;
	/** Progress along the route, drift hysteresis counters, and ticks since the last local search. */
	private static final RouteTracker tracker = new RouteTracker();
	private static int since;
	/** How fast the player is on their skis. */
	private static double pace;
	private static final double[] cornerX = new double[ARROW.length], cornerZ = new double[ARROW.length];

	private RouteGuide() {
	}

	/** Shows the way to a place from where the player is, in place of any that is shown. */
	public static void go(Player player, double x, double z) {
		stop();
		on = true;
		asked = true;
		told = true;
		level = player.level();
		there = true;
		thereX = x;
		thereZ = z;
	}

	/** Follows a pre-planned recommended route to its endpoint, refining the near stretch locally. */
	public static void follow(Player player, Route chosen) {
		stop();
		if (chosen == null || chosen.size < 2) {
			return;
		}
		on = true;
		asked = true;
		told = true;
		level = player.level();
		there = true;
		thereX = chosen.x[chosen.size - 1];
		thereZ = chosen.z[chosen.size - 1];
		plan = chosen;
		route = chosen;
		lockedPlan = true;
		tracker.align(chosen, player.getX(), player.getZ(), 0);
		first = false;
		fresh = true;
		sinceAsked = 0;
		askedX = player.getX();
		askedZ = player.getZ();
	}

	/** Shows no way any more. */
	public static void forget() {
		stop();
	}

	/** Whether a way is shown, or is being looked for to be. */
	public static boolean going() {
		return on;
	}

	/** Whether that is to a place, which is then at {@link #thereX} and {@link #thereZ}. */
	public static boolean bound() {
		return on && there;
	}

	public static double thereX() {
		return thereX;
	}

	public static double thereZ() {
		return thereZ;
	}

	/** The way that is shown, if one has been found, of which the player is nearest to the point {@link #at}. */
	@Nullable
	public static Route route() {
		return on ? route : null;
	}

	public static int at() {
		return tracker.at;
	}

	/** The colour that a point of a way is marked in, each part of it from none to 1. */
	public static float[] colour(Route route, int point) {
		float slope = route.slope[point];
		return route.speed[point] <= 0 ? YELLOW : slope < EASY ? GREEN : slope < MIDDLING ? BLUE : slope < HARD ? RED : BLACK;
	}

	private static void stop() {
		searchGen++;
		profileRequest++;
		terrainRequest++;
		if (remote != null) remote.cancel();
		remote = null;
		extendingPlan = false;
		extendingBase = null;
		serverPlan = null;
		terrainWaiting = false;
		on = false;
		asked = false;
		told = false;
		there = false;
		level = null;
		route = null;
		search = null;
		anchorRoute = null;
		plan = null;
		first = true;
		fresh = false;
		guided = false;
		mislaid = false;
		lockedPlan = false;
		abandoned = false;
		awaited = -1;
		sinceAsked = ASK_AGAIN;
		since = 0;
		tracker.reset();
	}

	/** Called each tick for the player of this client. */
	public static void tick(Player player) {
		while (ROUTE.consumeClick()) {
			if (on) {
				stop();
				player.displayClientMessage(Component.translatable("message.ski.route.off"), true);
			} else {
				on = true;
				asked = true;
				told = true;
				level = player.level();
			}
		}
		if (on && level != player.level()) {
			// The way was in the world that was left.
			stop();
		}
		if (!on) {
			return;
		}
		if (routeMode != ClientConfig.routeMode) {
			routeMode = ClientConfig.routeMode;
			searchGen++;
			if (remote != null) remote.cancel();
			remote = null;
			extendingPlan = false;
			extendingBase = null;
			serverPlan = plan = route = anchorRoute = null;
			search = null;
			terrainWaiting = false;
			profileRequest++;
			terrainRequest++;
			first = asked = told = true;
			fresh = guided = mislaid = lockedPlan = abandoned = false;
			awaited = -1;
			sinceAsked = ASK_AGAIN;
			since = 0;
			tracker.reset();
		}
		RiderState state = RiderState.of(player);
		boolean grounded = state.skiing ? !state.airborne : player.onGround();
		boolean crashing = state.isCrashing();
		pace = state.skiing ? state.speed : 0;
		double away = Math.hypot(thereX - player.getX(), thereZ - player.getZ());
		if (there && away < COME) {
			stop();
			player.displayClientMessage(Component.translatable("message.ski.route.there"), true);
			return;
		}
		// To a place the way goes as far as that is, and is planned by the server if it is further than can be seen from here.
		int reach = there ? Mth.ceil(away) : ClientConfig.reach;
		boolean beyond = there ? Math.max(Math.abs(thereX - player.getX()), Math.abs(thereZ - player.getZ())) > Route.REACH - EDGE : reach > Route.REACH;
		Route.Wish wish = (there ? Route.Wish.to(ClientConfig.gentle, thereX, thereZ) : Route.Wish.down(ClientConfig.gentle)).withMode(routeMode);
		RouteTracker.Action driftAction = tracker.tick(route, player.getX(), player.getZ(), pace, grounded, crashing, lockedPlan);
		if (driftAction == RouteTracker.Action.ABANDON) {
			plan = null;
			lockedPlan = false;
			mislaid = true;
			abandoned = true;
			tracker.clearDrift();
			if (search != null && searchKind != SearchKind.INITIAL) {
				search = null;
				anchorRoute = null;
			}
			if (remote != null && extendingPlan) {
				remote.cancel();
				remote = null;
				extendingPlan = false;
				extendingBase = null;
				awaited = -1;
			}
		}
		since++;
		sinceAsked++;
		if (awaited >= 0 && ++awaited > GIVEN_UP) {
			awaited = -1;
			if (remote != null) {
				remote.cancel();
				remote = null;
				if (extendingPlan) {
					extendingPlan = false;
					extendingBase = null;
				} else if (serverPlan != null) {
					acceptPlan(serverPlan);
				}
			}
		}
		// A way that is to go further than can be seen from here is planned from LOD/server terrain: at first, again
		// after the player genuinely abandons a plan, or by seamlessly extending the tail of a free-descent plan.
		double moved = Math.hypot(player.getX() - askedX, player.getZ() - askedZ);
		boolean needFreshPlan = first || plan == null || mislaid && moved >= MISLAID;
		boolean needExtendPlan = !needFreshPlan && !there && plan != null && !mislaid && route != null
				&& moved >= Math.max(MISLAID, reach / 4) && route.size - tracker.at < reach / 2;
		if (beyond && grounded && !crashing && awaited < 0 && remote == null && sinceAsked >= ASK_AGAIN && (needFreshPlan || needExtendPlan)) {
			var source = LodTerrain.open(player.level());
			boolean sent = false;
			if (needExtendPlan) {
				if (source != null) {
					int last = plan.size - 1;
					double[] tan = plan.tangent(last);
					remote = new RemoteSearch(plan.x[last], plan.ground[last], plan.z[last], plan.speed[last], reach,
							Route.Wish.down(ClientConfig.gentle).withMode(routeMode), source, RouteGuidance.heading(tan[0], tan[1]));
					extendingPlan = true;
					extendingBase = plan;
					serverPlan = null;
					terrainWaiting = ClientNetwork.send(new PlanTerrainAskPayload(++terrainRequest, remote.area()));
					sent = true;
				} else if (route.size - tracker.at < Route.REACH + 64) {
					// Without local LOD, wait until near the end of the active plan before asking the server for a replacement.
					sent = askRoute(new WayAskPayload(reach, (float) pace, ClientConfig.gentle, false, 0, 0));
				}
			} else {
				WayAskPayload request = new WayAskPayload(reach, (float) pace, ClientConfig.gentle, there, thereX, thereZ);
				if (source != null) {
					remote = new RemoteSearch(player.getX(), player.getY(), player.getZ(), request.speed(), reach,
							request.wish(player.getX(), player.getZ()).withMode(routeMode), source);
					extendingPlan = false;
					extendingBase = null;
					serverPlan = null;
					terrainWaiting = ClientNetwork.send(new PlanTerrainAskPayload(++terrainRequest, remote.area()));
					// Older servers can still supply their original route if terrain packets are unavailable.
					if (!terrainWaiting) askRoute(request);
					sent = true;
				} else {
					sent = askRoute(request);
				}
			}
			if (sent) {
				awaited = 0;
				sinceAsked = 0;
				askedX = player.getX();
				askedZ = player.getZ();
				if (needFreshPlan) {
					mislaid = false;
				}
			}
		}
		if (remote != null && remote.look(player.level(), 1_500_000L, terrainWaiting && awaited < HELD)) {
			Route found = remote.route();
			remote.cancel();
			remote = null;
			terrainWaiting = false;
			if (extendingPlan) {
				Route base = extendingBase;
				extendingPlan = false;
				extendingBase = null;
				awaited = -1;
				if (found != null && !found.lost && base != null && plan == base) {
					plan = Route.append(base, found);
					if (route != null && Math.hypot(route.x[route.size - 1] - base.x[base.size - 1], route.z[route.size - 1] - base.z[base.size - 1]) < 16) {
						route = Route.append(route, found);
					}
				}
			} else if (found != null && (!there || !found.lost)) {
				awaited = -1;
				acceptPlan(found);
			} else if (serverPlan != null) {
				awaited = -1;
				acceptPlan(serverPlan);
			} else {
				// A cache with gaps must not make a destination unreachable when server prediction can bridge them.
				boolean sent = askRoute(new WayAskPayload(reach, (float) pace, ClientConfig.gentle, there, thereX, thereZ));
				awaited = sent ? 0 : -1;
				if (!sent) acceptPlan(found);
			}
		}
		// Local refinement keeps the skier's active corridor steady: mild carving drift within tolerance never replans,
		// moderate drift smoothly rejoins ahead, and forward extension locks the immediate observed stretch in front.
		boolean comes = there && route != null && route.seen >= route.size && Math.hypot(route.x[route.size - 1] - thereX, route.z[route.size - 1] - thereZ) < COME;
		boolean runningOut = route != null && !comes && tracker.at >= (route.seen < route.size ? route.seen : route.size) - RouteTracker.RUNNING_OUT;
		if (search == null && grounded && !crashing && !(asked && (remote != null || awaited >= 0 && awaited < HELD))) {
			double dirX = 0, dirZ = 0;
			if (state.skiing && pace > 0.2) {
				float yaw = state.heading * Mth.DEG_TO_RAD;
				dirX = -Mth.sin(yaw);
				dirZ = Mth.cos(yaw);
			}
			if (route == null || fresh || abandoned) {
				Route ref = abandoned ? null : (plan != null ? plan : route);
				RouteGuidance g = ref != null ? RouteGuidance.sticky(ref, 0, dirX, dirZ)
						: (dirX != 0 || dirZ != 0 ? RouteGuidance.heading(dirX, dirZ) : null);
				search = new Search(player.getX(), player.getY(), player.getZ(), pace, there ? Route.REACH : reach, plan, wish, g);
				searchKind = SearchKind.INITIAL;
				activeSearchGen = searchGen;
				guided = plan != null;
				fresh = false;
				abandoned = false;
				since = 0;
			} else if (since >= RouteTracker.AGAIN && driftAction == RouteTracker.Action.REJOIN) {
				if (route.size - tracker.at >= 20 || plan != null) {
					Route rejoinTarget = route.size - tracker.at >= 20 ? route : plan;
					int rejoinFrom = rejoinTarget == route ? tracker.at : 0;
					int rejoinReach = !runningOut && route.seen - tracker.at > RouteTracker.RUNNING_OUT + 16
							? Math.min(Route.REACH, Math.max(72, Mth.ceil(tracker.off) + 72))
							: (there ? Route.REACH : Math.min(reach, Route.REACH));
					search = new Search(player.getX(), player.getY(), player.getZ(), pace, rejoinReach, plan, wish,
							RouteGuidance.rejoin(rejoinTarget, rejoinFrom, dirX, dirZ));
					searchKind = SearchKind.REJOIN;
					activeSearchGen = searchGen;
					guided = true;
					since = 0;
				} else {
					RouteGuidance g = dirX != 0 || dirZ != 0 ? RouteGuidance.heading(dirX, dirZ) : null;
					search = new Search(player.getX(), player.getY(), player.getZ(), pace, there ? Route.REACH : reach, plan, wish, g);
					searchKind = SearchKind.INITIAL;
					activeSearchGen = searchGen;
					guided = plan != null;
					since = 0;
				}
			} else if (since >= RouteTracker.AGAIN && runningOut) {
				int lockEnd = tracker.anchorForExtend(route);
				if (lockEnd > 0) {
					double[] tan = route.tangent(lockEnd);
					double anchorSpeed = Math.max(route.speed[lockEnd], pace);
					anchorRoute = route;
					anchorFrom = Math.max(0, tracker.at - 6);
					anchorLockEnd = lockEnd;
					search = new Search(route.x[lockEnd], route.ground[lockEnd], route.z[lockEnd], anchorSpeed,
							there ? Route.REACH : reach, plan, wish, RouteGuidance.sticky(route, lockEnd, tan[0], tan[1]));
					searchKind = SearchKind.EXTEND;
				} else {
					search = new Search(player.getX(), player.getY(), player.getZ(), pace,
							there ? Route.REACH : reach, plan, wish, RouteGuidance.sticky(route, tracker.at, dirX, dirZ));
					searchKind = SearchKind.INITIAL;
				}
				activeSearchGen = searchGen;
				guided = plan != null;
				since = 0;
			}
		}
		if (search != null && search.look(player.level(), asked ? ASKED : KEPT)) {
			Route found = search.route();
			SearchKind completedKind = searchKind;
			int completedGen = activeSearchGen;
			Route base = anchorRoute;
			int from = anchorFrom, lock = anchorLockEnd;
			search = null;
			anchorRoute = null;
			if (completedGen == searchGen) {
				if (completedKind == SearchKind.REJOIN) {
					if (route != null && tracker.backInCorridor(pace)) {
						// Skier already carved back onto the trail while the search ran; leave the trail untouched.
						tracker.clearDrift();
					} else if (found != null && !found.lost) {
						route = found;
						tracker.align(route, player.getX(), player.getZ(), 0);
						tracker.clearDrift();
					} else {
						tracker.noteFailure();
					}
				} else if (completedKind == SearchKind.EXTEND) {
					if (found != null && (!guided || !found.lost) && base != null) {
						int prevAt = tracker.at;
						route = Route.prepend(base, from, lock, found, pace);
						tracker.align(route, player.getX(), player.getZ(), Math.max(0, prevAt - from));
						tracker.lostStreak = 0;
					} else {
						tracker.noteFailure();
						if (tracker.lostStreak >= RouteTracker.LOST_LIMIT && route != null
								&& tracker.at >= (route.seen < route.size ? route.seen : route.size) - END) {
							plan = null;
							lockedPlan = false;
							mislaid = true;
							tracker.clearDrift();
							if (found != null) {
								route = found;
								tracker.align(route, player.getX(), player.getZ(), 0);
							}
						}
					}
				} else {
					if (guided && (found == null || found.lost) && !fresh) {
						tracker.noteFailure();
						if (route == null || tracker.lostStreak >= RouteTracker.LOST_LIMIT) {
							// The plan is genuinely unreachable or left behind.
							plan = null;
							lockedPlan = false;
							mislaid = true;
							tracker.clearDrift();
							if (found != null) {
								route = found;
								tracker.align(route, player.getX(), player.getZ(), 0);
							}
						}
					} else if (found != null) {
						if (told) {
							player.displayClientMessage(!there ? Component.translatable("message.ski.route", Math.round(found.drop), Math.round(found.length))
									: Component.translatable(found.drop < 0 ? "message.ski.route.up" : "message.ski.route.to", Math.round(found.length), Math.abs(Math.round(found.drop))), true);
							told = false;
						}
						route = found;
						tracker.align(route, player.getX(), player.getZ(), 0);
						tracker.clearDrift();
					} else if (asked || route == null || tracker.at >= route.size - END) {
						player.displayClientMessage(Component.translatable(!asked ? "message.ski.route.end" : there ? "message.ski.route.nowhere" : "message.ski.route.none"), true);
						stop();
					}
				}
			}
			asked = false;
		}
	}

	/** Had from the server: the way that it has planned, some time after it was asked. */
	public static void planned(WayPayload way) {
		if (routeMode != Route.Mode.BALANCED || ClientConfig.routeMode != routeMode) return;
		plannedRoute(way);
	}

	private static boolean askRoute(WayAskPayload request) {
		if (routeMode == Route.Mode.BALANCED) return ClientNetwork.send(request);
		return ClientNetwork.send(new ProfileAskPayload(++profileRequest, routeMode, request));
	}

	public static void planned(ProfileWayPayload payload) {
		if (payload.request() != profileRequest || payload.mode() != routeMode || ClientConfig.routeMode != routeMode) return;
		plannedRoute(payload.way());
	}

	private static void plannedRoute(WayPayload way) {
		if (!on || awaited < 0 || extendingPlan) {
			return;
		}
		if (remote != null) { serverPlan = way.route(); return; }
		awaited = -1;
		acceptPlan(way.route());
	}

	public static void terrain(PlanTerrainPayload payload) {
		if (on && remote != null && payload.request() == terrainRequest) remote.fallback(payload.map());
	}

	private static void acceptPlan(Route made) {
		plan = made;
		fresh = plan != null;
		// The player is told of the way as soon as there is one, and again if it then turns out to go on.
		told |= first && plan != null;
		first = false;
	}

	/** How high the ground is at a place: as it was looked at for the way, or as the world has it there now, or NaN if it has not. */
	private static float ground(Route route, Level level, double x, double z) {
		float ground = route.ground(x, z);
		return Float.isNaN(ground) ? WorldGround.height(level, x, z) : ground;
	}

	/** How high the ground is under a point of the way: what was planned is over ground that was guessed at, until the world is there to say better. */
	private static float ground(Route route, Level level, int point) {
		float ground = point < route.seen ? route.ground[point] : WorldGround.height(level, route.x[point], route.z[point]);
		return Float.isNaN(ground) ? route.ground[point] : ground;
	}

	/** Draws what is left of the way, in the world as the camera sees it. */
	public static void render(Camera camera, float partialTick) {
		Route route = RouteGuide.route;
		Minecraft minecraft = Minecraft.getInstance();
		if (!on || route == null || minecraft.level == null || minecraft.level != level || minecraft.options.hideGui) {
			return;
		}
		Vec3 eye = camera.getPosition();
		float time = camera.getEntity().tickCount + partialTick;
		MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
		VertexConsumer consumer = buffers.getBuffer(RenderType.debugQuads());
		int last = route.size - 1;
		int at = Math.min(tracker.at, last);
		for (int i = Math.min(last, (at + EVERY - 1) / EVERY * EVERY); i <= last; i = i < last && i + EVERY > last ? last : i + EVERY) {
			// The further off, the bigger and the fewer.
			double away = Math.hypot(route.x[i] - eye.x, route.z[i] - eye.z);
			if (away > SHOWN || i < last && i / EVERY % (away < FEWER ? 1 : away < 2 * FEWER ? 2 : 4) != 0) {
				continue;
			}
			int before = Math.max(0, i - 2), after = Math.min(last, i + 2);
			double alongX = route.x[after] - route.x[before], alongZ = route.z[after] - route.z[before], far = Math.hypot(alongX, alongZ);
			if (far < 1.0E-4) {
				continue;
			}
			alongX /= far;
			alongZ /= far;
			double grown = Math.min(GROWN, 1 + away / GROWS), half = HALF * grown;
			float middle = ground(route, minecraft.level, i);
			if (i == last) {
				// A line across the end, in squares of black and white.
				float y = middle + LIFT;
				for (int row = 0; row < 2; row++) {
					for (int square = -SQUARES; square < SQUARES; square++) {
						float[] colour = (row + square & 1) == 0 ? WHITE : BLACK;
						for (int corner = 0; corner < 4; corner++) {
							double along = (row + (corner == 1 || corner == 2 ? 1 : 0)) * SQUARE * half, across = (square + (corner >> 1)) * SQUARE * half;
							consumer.addVertex((float) (route.x[i] + alongX * along - alongZ * across - eye.x), (float) (y - eye.y),
									(float) (route.z[i] + alongZ * along + alongX * across - eye.z)).setColor(colour[0], colour[1], colour[2], SOLID);
						}
					}
				}
				break;
			}
			// Over the highest of the ground under it. A small one lies flat, the ground being in steps that it would be cut by,
			// laid along them; a big one covers many steps, and lies as the way slopes.
			float slope = route.slope[i], tilt = (float) (-slope * half * Mth.clamp((grown - FLAT) / FLAT, 0, 1)), top = middle;
			for (int corner = 0; corner < ARROW.length; corner++) {
				cornerX[corner] = route.x[i] + (alongX * ARROW[corner][0] - alongZ * ARROW[corner][1]) * half;
				cornerZ[corner] = route.z[i] + (alongZ * ARROW[corner][0] + alongX * ARROW[corner][1]) * half;
				float ground = ground(route, minecraft.level, cornerX[corner], cornerZ[corner]) - tilt * ARROW[corner][0];
				if (ground > top) {
					top = ground;
				}
			}
			float y = Math.min(top, middle + LIFT_MOST * (float) grown) + LIFT;
			float[] colour = colour(route, i);
			float light = Math.max(0, Mth.sin(i * WAVE - time * WAVE_RUNS));
			light *= light * WAVE_LIGHT;
			float red = Mth.lerp(light, colour[0], 1), green = Mth.lerp(light, colour[1], 1), blue = Mth.lerp(light, colour[2], 1);
			for (int corner : SIDES) {
				consumer.addVertex((float) (cornerX[corner] - eye.x), (float) (y + tilt * ARROW[corner][0] - eye.y), (float) (cornerZ[corner] - eye.z)).setColor(red, green, blue, SOLID);
			}
		}
		// The faster, the sooner a bend is told of: it is to be made ready for.
		double told = Math.max(BEND_FAR, pace * BEND_AHEAD);
		for (Route.Bend bend : route.bends()) {
			int i = bend.from(), ahead = i - at;
			if (ahead > told) {
				break;
			}
			double x = route.x[i] - eye.x, z = route.z[i] - eye.z, away = Math.hypot(x, z);
			if (ahead < BEND_NEAR || away < 1.0E-4) {
				continue;
			}
			// The board is turned to whoever looks at it, and stands upright; its marks point to where the way comes out of the bend.
			double acrossX = -z / away, acrossZ = x / away;
			float way = (route.x[bend.to()] - route.x[i]) * acrossX + (route.z[bend.to()] - route.z[i]) * acrossZ < 0 ? -1 : 1;
			float grown = (float) Math.min(GROWN, 1 + away / GROWS), half = (float) BOARD * grown;
			float y = ground(route, minecraft.level, i) + BOARD_OVER + half - (float) eye.y;
			int marks = bend.radius() < HAIRPIN ? 3 : bend.radius() < SHARP ? 2 : 1;
			float wide = ((marks - 1) * MARK_APART + ARROW_LONG * MARK) / 2 + MARK_IN;
			float solid = SOLID * (float) Mth.clamp((told - ahead) / (told * BEND_COMES), 0, 1);
			for (int corner = 0; corner < 4; corner++) {
				float across = (corner < 2 ? -wide : wide) * half;
				consumer.addVertex((float) (x + acrossX * across), y + (corner == 1 || corner == 2 ? half : -half), (float) (z + acrossZ * across)).setColor(BLACK[0], BLACK[1], BLACK[2], solid);
			}
			float[] colour = pace > bend.limit() ? RED : YELLOW;
			float light = pace > bend.limit() ? Math.max(0, Mth.sin(time * FLASH)) : 0;
			float red = Mth.lerp(light, colour[0], 1), green = Mth.lerp(light, colour[1], 1), blue = Mth.lerp(light, colour[2], 1);
			// A little nearer than the board, to be seen in front of it.
			double nearX = x - x / away * MARK_PROUD * grown, nearZ = z - z / away * MARK_PROUD * grown;
			for (int mark = 0; mark < marks; mark++) {
				for (int corner : SIDES) {
					float across = way * ((mark - (marks - 1) / 2F) * MARK_APART + (ARROW[corner][0] + ARROW_OFF) * MARK) * half;
					consumer.addVertex((float) (nearX + acrossX * across), y + ARROW[corner][1] * MARK * half, (float) (nearZ + acrossZ * across)).setColor(red, green, blue, solid);
				}
			}
		}
		buffers.endBatch(RenderType.debugQuads());
	}
}
