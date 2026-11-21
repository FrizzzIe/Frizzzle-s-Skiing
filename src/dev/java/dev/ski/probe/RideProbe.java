package dev.ski.probe;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.DoubleBinaryOperator;
import java.util.function.DoublePredicate;
import java.util.function.IntBinaryOperator;
import java.util.function.IntFunction;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntUnaryOperator;

import dev.ski.Ski;
import dev.ski.core.rider.Forces;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.route.Route;
import dev.ski.core.route.RouteFinder;
import dev.ski.core.terrain.Surface;
import dev.ski.map.MapSurvey;
import dev.ski.network.AttitudePayload;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;
import dev.ski.network.WayPayload;
import dev.ski.registry.ModItems;
import dev.ski.rider.Attitude;
import dev.ski.rider.GearItem;
import dev.ski.rider.Physics;
import dev.ski.rider.RiderState;
import dev.ski.route.Planner;
import dev.ski.route.Search;
import dev.ski.terrain.Guesses;
import dev.ski.terrain.Terrain;
import dev.ski.terrain.WorldGround;
import org.joml.Quaternionf;

import org.spongepowered.asm.mixin.MixinEnvironment;

import com.mojang.authlib.GameProfile;
import com.mojang.datafixers.util.Pair;

import net.minecraft.core.BlockPos;
import io.netty.buffer.Unpooled;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.Vec3;

/**
 * Development aids. With {@code -Dski.probe=true}: once the server is up, builds a few pistes in the
 * sky, sends a skier without a client down each of them and logs how that goes. It is the one way to watch
 * the physics at work without anyone at the controls.
 */
public final class RideProbe {
	private static final String PROPERTY = "ski.probe";
	/** Where the pistes are built: all of them start here and run towards positive z. */
	private static final int X = 0, Y = 280, Z = 0;
	private static final int LENGTH = 230, DEPTH = 75;
	/** The widest piste built, which every narrower one after it has to clear away. */
	private static final int WIDEST = 40;
	/** Where along the piste a pillar four blocks high stands, a block to the side of the line. */
	private static int pillar = Integer.MIN_VALUE;
	/** What the piste is made of, and from where along it it is stone instead. */
	private static Block surface = Blocks.SNOW_BLOCK;
	private static int stone = Integer.MAX_VALUE;
	/** Which way the skier throws their weight, by how many ticks they have been in the air. */
	private static IntUnaryOperator weight = aloft -> 0;
	/** And to which side, to the right if positive. */
	private static IntUnaryOperator side = aloft -> 0;
	/** The radio's yaw stick, about the body's up axis, rather than the Input record's world yaw. */
	private static IntUnaryOperator yaw = aloft -> 0;
	/** Where along the piste the skier holds the key to jump down, whatever else they are told. */
	private static DoublePredicate gathering = z -> false;
	/** What the skier has in their hands, where a pole would be. */
	private static ItemStack mainHand = ItemStack.EMPTY, offHand = ItemStack.EMPTY;
	/** How far the ways down that are planned for following go, how many times at most one is looked for along it, and for how long, in nanoseconds. */
	private static final int FAR = 1024, HOPS = 80;
	/** How many of the highest places around ways down are planned from, and how far apart they are at the least. */
	private static final int TOPS = 3, TOPS_APART = 1200;
	/** Where a piste is built in the sky, how long it is, how far down it goes, and how far it winds to either side. */
	private static final int PISTE_X = 6000, PISTE_Y = 316, PISTE_Z = 3000, PISTE = 1500, PISTE_DROPS = 120, PISTE_WINDS = 40, PISTE_WIDE = 24;
	private static final long HOPPING = 100_000_000_000L;
	private static final UUID SKIER = UUID.nameUUIDFromBytes("ski probe".getBytes(StandardCharsets.UTF_8));

	private RideProbe() {
	}

	/** What the skier is told to do at a tick: a jump is the key for it held down. */
	private record Input(float forward, float left, boolean jump, boolean tuck, float yaw) {
		static final Input NONE = new Input(0, 0, false, false, 0);
		static final Input PUSH = new Input(1, 0, false, false, 0);
		static final Input BRAKE = new Input(-1, 0, false, false, 0);
	}

	/**
	 * With {@code -Dski.audit=true}, loads every class that a mixin is for, so that one that does not fit its
	 * class fails here and now, and not when a player first puts skis on.
	 */
	public static void audit() {
		if (Boolean.getBoolean("ski.audit")) {
			MixinEnvironment.getCurrentEnvironment().audit();
			Ski.LOGGER.info("[audit] every mixin has been applied");
		}
	}

	public static void onServerStarted(MinecraftServer server) {
		audit();
		if (Boolean.getBoolean("ski.tellus.probe")) {
			try {
				TellusProbe.run(server.overworld());
			} catch (ReflectiveOperationException | RuntimeException | AssertionError failure) {
				throw new IllegalStateException("Tellus prediction probe failed", failure);
			}
			server.halt(false);
			return;
		}
		if (!Boolean.getBoolean(PROPERTY)) {
			return;
		}
		if (System.getProperty("ski.route") != null) {
			try {
				routes(server.overworld());
			} catch (RuntimeException e) {
				Ski.LOGGER.error("[probe] failed", e);
			}
			server.halt(false);
			return;
		}
		if (Boolean.getBoolean("ski.octant")) {
			try {
				octants(server.overworld());
			} catch (RuntimeException e) {
				Ski.LOGGER.error("[probe] failed", e);
			}
			server.halt(false);
			return;
		}
		try {
			ServerLevel level = server.overworld();
			attitudes(level);
			stowing(level);
			tuckSpeed(level);
			// Height of the ground, in half blocks below the start, at each block along the piste.
			run(level, "flat: push 60, coast 40, brake", z -> 0, 160, 5, tick -> tick < 60 ? Input.PUSH : tick < 100 ? Input.NONE : Input.BRAKE);
			run(level, "1 in 2, then flat", z -> z < 8 ? 0 : z < 88 ? -((z - 8) / 2) * 2 : -80, 160, 5, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "1 in 1, then flat", z -> z < 8 ? 0 : z < 58 ? -(z - 8) * 2 : -100, 110, 5, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "1 in 4 of half blocks", z -> z < 8 ? 0 : z < 128 ? -((z - 8) / 2) : -60, 200, 5, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "1 in 2, tucked", z -> z < 8 ? 0 : z < 150 ? -((z - 8) / 2) * 2 : -142, 150, 10,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, tick >= 25, 0));
			run(level, "kicker", z -> z < 8 ? 0 : z < 58 ? -((z - 8) / 2) * 2 : z < 68 ? -50 : z < 74 ? -50 + (z - 68) : z < 84 ? -400 : z < 150 ? -56 - ((z - 84) / 2) * 2 : -122,
					150, 1, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "hop on the flat: the key down for a tick at 50", z -> 0, 90, 1, tick -> new Input(tick < 50 ? 1 : 0, 0, tick == 50, false, 0));
			run(level, "jump on the flat: the key held from tick 40 and let go at 50", z -> 0, 90, 1,
					tick -> new Input(tick < 50 ? 1 : 0, 0, tick >= 40 && tick < 50, false, 0));
			run(level, "jump at speed on 1 in 2, let go at tick 60", z -> z < 8 ? 0 : -((z - 8) / 2) * 2, 100, 1,
					tick -> new Input(tick < 25 ? 1 : 0, 0, tick >= 50 && tick < 60, false, 0));
			run(level, "down 1 in 2 and up again", z -> z < 8 ? 0 : z < 48 ? -((z - 8) / 2) * 2 : z < 60 ? -40 : -40 + ((z - 60) / 2) * 2, 260, 5,
					tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "down 1 in 1 for 60 and up 1 in 2", z -> z < 8 ? 0 : z < 68 ? -(z - 8) * 2 : z < 80 ? -120 : -120 + ((z - 80) / 2) * 2, 260, 5,
					tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "down 1 in 2 for 5 and up again", z -> z < 8 ? 0 : z < 18 ? -((z - 8) / 2) * 2 : z < 24 ? -10 : -10 + ((z - 24) / 2) * 2, 200, 5,
					tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "down 1 in 2 for 20, over a bump of 3, and on down", z -> z < 8 ? 0 : z < 48 ? -((z - 8) / 2) * 2 : z < 54 ? -40
					: z < 60 ? -40 + (z - 54) : z < 66 ? -34 - (z - 60) : z < 72 ? -40 : -40 - ((z - 72) / 2) * 2, 160, 5, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, 40, "turning across 1 in 2: left at tick 50, right at 80, left at 110", z -> z < 8 ? 0 : -((z - 8) / 2) * 2, 140, 2,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 50 ? 0 : tick < 80 ? -70 : tick < 110 ? 70 : -70));
			run(level, "braking on 1 in 2 from tick 60", z -> z < 8 ? 0 : -((z - 8) / 2) * 2, 160, 5, tick -> tick < 25 ? Input.PUSH : tick < 60 ? Input.NONE : Input.BRAKE);
			run(level, "braking on 1 in 1 from tick 40", z -> z < 8 ? 0 : -(z - 8) * 2, 160, 5, tick -> tick < 25 ? Input.PUSH : tick < 40 ? Input.NONE : Input.BRAKE);
			run(level, "braking on 1 in 4 of half blocks from tick 60", z -> z < 8 ? 0 : -(z - 8) / 2, 160, 5,
					tick -> tick < 25 ? Input.PUSH : tick < 60 ? Input.NONE : Input.BRAKE);
			run(level, "braking on 1 in 8 of half blocks from tick 60", z -> z < 8 ? 0 : -(z - 8) / 4, 160, 5,
					tick -> tick < 25 ? Input.PUSH : tick < 60 ? Input.NONE : Input.BRAKE);
			run(level, "braking all the way down 1 in 2", z -> z < 8 ? 0 : -((z - 8) / 2) * 2, 260, 10, tick -> tick < 25 ? Input.PUSH : Input.BRAKE);
			run(level, "1 in 2 for 20, then flat, braking from tick 90", z -> z < 8 ? 0 : z < 48 ? -((z - 8) / 2) * 2 : -40, 220, 5,
					tick -> tick < 25 ? Input.PUSH : tick < 90 ? Input.NONE : Input.BRAKE);
			run(level, 40, "braking on 1 in 2 from tick 60, and turned across it at 100",z -> z < 8 ? 0 : -((z - 8) / 2) * 2, 200, 5,
					tick -> new Input(tick < 25 ? 1 : tick < 60 ? 0 : tick < 130 ? -1 : 0, 0, false, false, tick < 100 ? 0 : -90));
			run(level, "into a wall", z -> z < 14 ? 0 : 6, 70, 2, tick -> Input.PUSH);
			run(level, "off a cliff of 6 at speed", z -> z < 8 ? 0 : z < 48 ? -((z - 8) / 2) * 2 : z < 56 ? -40 : z < 100 ? -52 - ((z - 56) / 2) * 2 : -96, 150, 1,
					tick -> tick < 25 ? Input.PUSH : Input.NONE);
			pillar = 30;
			run(level, "1 in 2 with a pillar of 4 beside the line", z -> z < 8 ? 0 : -((z - 8) / 2) * 2, 80, 2, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			pillar = Integer.MIN_VALUE;
			// A mountain sixty blocks high, a run-out, a kicker and a landing nine or so blocks under its lip.
			IntUnaryOperator steepKicker = z -> z < 8 ? 0 : z < 68 ? -(z - 8) * 2 : z < 80 ? -120 : z < 84 ? -118 + (z - 80) * 2 : -130;
			IntUnaryOperator longKicker = z -> z < 8 ? 0 : z < 68 ? -(z - 8) * 2 : z < 80 ? -120 : z < 86 ? -119 + (z - 80) : -130;
			IntUnaryOperator gentleMountain = z -> z < 8 ? 0 : z < 128 ? -((z - 8) / 2) * 2 : z < 140 ? -120 : z < 146 ? -119 + (z - 140) : -130;
			run(level, "mountain of 60 at 1 in 1, kicker of 4 at 1 in 1", steepKicker, 185, 1, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "mountain of 60 at 1 in 1, kicker of 3 at 1 in 2", longKicker, 160, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "mountain of 60 at 1 in 1, kicker of 3 at 1 in 2, pushing on all the way", longKicker, 160, 20, tick -> Input.PUSH);
			run(level, "mountain of 60 at 1 in 2, kicker of 3 at 1 in 2, pushing on all the way", gentleMountain, 220, 20, tick -> Input.PUSH);
			// What a jump off a kicker is worth, by where the key is let go. The lip of this one is at 86, and its foot at 80.
			gathering = z -> z >= 70 && z < 85.5;
			run(level, "kicker of 3 at 1 in 2, jumped off the lip", longKicker, 200, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			gathering = z -> z >= 70 && z < 80;
			run(level, "kicker of 3 at 1 in 2, jumped at the foot of it", longKicker, 200, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			gathering = z -> z >= 70 && z < 88.5;
			run(level, "kicker of 3 at 1 in 2, jumped a moment late", longKicker, 200, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			gathering = z -> z >= 70 && z < 100;
			run(level, "kicker of 3 at 1 in 2, the key held for too long", longKicker, 200, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			// A small one come to slowly, with its lip at 44: the jump is most of the flight.
			IntUnaryOperator smallKicker = z -> z < 8 ? 0 : z < 28 ? -((z - 8) / 2) * 2 : z < 40 ? -20 : z < 44 ? -19 + (z - 40) : -26;
			gathering = z -> false;
			run(level, "hill of 10, kicker of 2 at 1 in 2", smallKicker, 140, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			gathering = z -> z >= 43 && z < 43.6;
			run(level, "hill of 10, kicker of 2 at 1 in 2, hopped off the lip", smallKicker, 140, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			gathering = z -> z >= 34 && z < 43.6;
			run(level, "hill of 10, kicker of 2 at 1 in 2, jumped off the lip", smallKicker, 140, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			gathering = z -> false;
			run(level, "1 in 2 for 20, then flat for 190", z -> z < 8 ? 0 : z < 48 ? -((z - 8) / 2) * 2 : -40, 400, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "1 in 1 for 30, then 1 in 8", z -> z < 8 ? 0 : z < 38 ? -(z - 8) * 2 : z < 218 ? -60 - (z - 38) / 4 : -105, 180, 10, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			// Turns on the flat, where nothing but the edges has a say in what speed is left after them.
			IntUnaryOperator runOut = z -> z < 8 ? 0 : z < 48 ? -((z - 8) / 2) * 2 : -40;
			run(level, 40, "sweeping through 90 on the flat, 3 a tick from tick 90", runOut, 132, 2,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, -Mth.clamp((tick - 90) * 3, 0, 90)));
			run(level, 40, "sweeping through 90 on the flat, 6 a tick from tick 90", runOut, 132, 2,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, -Mth.clamp((tick - 90) * 6, 0, 90)));
			run(level, 40, "sweeping right round on the flat, 3 a tick from tick 90", runOut, 215, 3,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, -Mth.clamp((tick - 90) * 3, 0, 360)));
			run(level, 40, "turning 30 on the flat at once at tick 90", runOut, 124, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 90 ? 0 : -30));
			run(level, 40, "turning 60 on the flat at once at tick 90", runOut, 124, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 90 ? 0 : -60));
			run(level, 40, "turning 90 on the flat at once at tick 90", runOut, 124, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 90 ? 0 : -90));
			run(level, 40, "turning 90 on the flat at once at tick 90, and braking", runOut, 124, 2, tick -> new Input(tick < 25 ? 1 : tick < 90 ? 0 : -1, 0, false, false, tick < 90 ? 0 : -90));
			run(level, 40, "turning 45 on the flat at once at tick 90, and back at 96", runOut, 124, 2,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick >= 90 && tick < 96 ? -45 : 0));
			run(level, 40, "turning right about on the flat at once at tick 90", runOut, 140, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 90 ? 0 : 180));
			IntUnaryOperator shortRunOut = z -> z < 8 ? 0 : z < 18 ? -((z - 8) / 2) * 2 : -10;
			run(level, 40, "slowly, sweeping through 90 on the flat, 6 a tick from tick 70", shortRunOut, 100, 2,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, -Mth.clamp((tick - 70) * 6, 0, 90)));
			run(level, 40, "slowly, turning 90 on the flat at once at tick 70", shortRunOut, 100, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 70 ? 0 : -90));
			run(level, 40, "slowly, turning right about on the flat at once at tick 70", shortRunOut, 110, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 70 ? 0 : 180));
			// Skis that come down pointing another way than they are going, having been turned in the air.
			IntUnaryOperator table = z -> z < 8 ? 0 : z < 58 ? -((z - 8) / 2) * 2 : z < 68 ? -50 : z < 74 ? -50 + (z - 68) : -56;
			run(level, 40, "kicker on to the flat, landed straight", table, 170, 2, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, 40, "kicker on to the flat, landed with the skis turned 30", table, 170, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 114 ? 0 : -30));
			run(level, 40, "kicker on to the flat, landed with the skis turned 60", table, 170, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 114 ? 0 : -60));
			run(level, 40, "kicker on to the flat, landed with the skis turned 90", table, 170, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 114 ? 0 : -90));
			run(level, 40, "kicker on to the flat, turned half round in the air", table, 170, 2,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, -Mth.clamp((tick - 112) * 18, 0, 180)));
			run(level, 40, "kicker on to the flat, turned right round in the air", table, 170, 2,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, -Mth.clamp((tick - 112) * 18, 0, 360)));
			// Turning over in the air, off the kicker that gives the longest flight.
			weight = aloft -> aloft > 0 && aloft <= 22 ? 1 : 0;
			run(level, "front flip: weight forward for the first 22 ticks of the flight", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			weight = aloft -> aloft > 0 && aloft <= 42 ? -1 : 0;
			run(level, "back flips: weight back for the first 42 ticks of the flight", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			weight = aloft -> aloft > 0 && aloft <= 8 ? 1 : 0;
			run(level, "left half way over: weight forward for 8 ticks", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			weight = aloft -> aloft > 0 && aloft <= 8 ? 1 : aloft > 20 && aloft <= 28 ? -1 : 0;
			run(level, "thought better of it: weight forward for 8 ticks, and back for 8 later", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			weight = aloft -> aloft > 0 ? 1 : 0;
			run(level, "weight forward all the way down", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "weight forward in a hop on the flat", z -> 0, 90, 200, tick -> new Input(tick < 50 ? 1 : 0, 0, tick == 50, false, 0));
			weight = aloft -> 0;
			side = aloft -> aloft > 0 && aloft <= 22 ? 1 : 0;
			run(level, "side flip: weight to the right for the first 22 ticks of the flight", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			side = aloft -> aloft > 0 && aloft <= 8 ? -1 : 0;
			run(level, "left half way over sideways: weight to the left for 8 ticks", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			weight = aloft -> aloft > 0 && aloft <= 13 ? 1 : 0;
			side = aloft -> aloft > 13 && aloft <= 26 ? 1 : 0;
			run(level, "half over forwards and then half over sideways, which is the right way up and the other way round", steepKicker, 185, 200,
					tick -> tick < 25 ? Input.PUSH : Input.NONE);
			weight = aloft -> aloft > 0 && aloft <= 22 ? -1 : 0;
			side = aloft -> aloft > 0 && aloft <= 22 ? 1 : 0;
			run(level, "over backwards and sideways at once", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			weight = aloft -> 0;
			side = aloft -> 0;
			yaw = aloft -> aloft > 0 && aloft <= 22 ? 1 : 0;
			run(level, "body-axis yaw: first 22 ticks of flight", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			side = aloft -> aloft > 0 && aloft <= 22 ? 1 : 0;
			run(level, "body-axis roll and yaw together", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			side = aloft -> 0;
			weight = aloft -> aloft > 0 && aloft <= 8 ? 1 : 0;
			yaw = aloft -> aloft > 8 && aloft <= 24 ? 1 : 0;
			run(level, "body-axis yaw after pitching near 90 degrees", steepKicker, 185, 200, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			weight = aloft -> 0;
			yaw = aloft -> 0;
			surface = Blocks.PACKED_ICE;
			run(level, "ice, flat: push 60, coast 100, brake", z -> 0, 220, 10, tick -> tick < 60 ? Input.PUSH : tick < 160 ? Input.NONE : Input.BRAKE);
			run(level, "ice, 1 in 2 for 20, then flat for 190", z -> z < 8 ? 0 : z < 48 ? -((z - 8) / 2) * 2 : -40, 400, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, 40, "ice, turning across 1 in 2: left at tick 50, right at 80, left at 110", z -> z < 8 ? 0 : -((z - 8) / 2) * 2, 140, 5,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 50 ? 0 : tick < 80 ? -70 : tick < 110 ? 70 : -70));
			run(level, 40, "ice, flat for 190, straight on", runOut, 140, 2, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, 40, "ice, turning 90 on the flat at once at tick 90", runOut, 140, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 90 ? 0 : -90));
			run(level, 40, "ice, turning right about on the flat at once at tick 90", runOut, 160, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 90 ? 0 : 180));
			run(level, 40, "ice, slowly, turning 90 on the flat at once at tick 70", shortRunOut, 110, 2, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 70 ? 0 : -90));
			// The poles, which go on adding speed on ice.
			run(level, "ice, flat: poles for 380", z -> 0, 380, 10, tick -> Input.PUSH);
			run(level, "ice, flat: poles for 120, coast 120, poles again", z -> 0, 380, 10, tick -> tick < 120 || tick >= 240 ? Input.PUSH : Input.NONE);
			run(level, "ice, flat: poles for 380, tucked", z -> 0, 380, 20, tick -> new Input(1, 0, false, true, 0));
			mainHand = new ItemStack(Items.STICK);
			run(level, "ice, flat: poles for 380 with one hand full", z -> 0, 380, 20, tick -> Input.PUSH);
			offHand = new ItemStack(Items.STICK);
			run(level, "ice, flat: poles for 380 with both hands full", z -> 0, 380, 20, tick -> Input.PUSH);
			mainHand = offHand = ItemStack.EMPTY;
			run(level, "ice, 1 in 4 of half blocks, poles all the way", z -> z < 8 ? 0 : z < 128 ? -((z - 8) / 2) : -60, 200, 5, tick -> Input.PUSH);
			run(level, "ice, up 1 in 8 of half blocks, poles all the way", z -> z < 8 ? 0 : (z - 8) / 4, 300, 10, tick -> Input.PUSH);
			run(level, "ice, flat: poles and a hop every 40", z -> 0, 200, 5, tick -> new Input(1, 0, tick % 40 == 39, false, 0));
			// Powder snow, which lets through whoever falls on it, sneaks on it or walks into it from the side.
			surface = Blocks.POWDER_SNOW;
			run(level, "powder, flat: push 60, coast 40, brake", z -> 0, 160, 10, tick -> tick < 60 ? Input.PUSH : tick < 100 ? Input.NONE : Input.BRAKE);
			run(level, "powder, 1 in 2 for 20, then flat for 190", z -> z < 8 ? 0 : z < 48 ? -((z - 8) / 2) * 2 : -40, 400, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "powder, 1 in 2, tucked", z -> z < 8 ? 0 : z < 150 ? -((z - 8) / 2) * 2 : -142, 150, 10,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, tick >= 25, 0));
			run(level, "powder, mountain of 60 at 1 in 1, kicker of 4 at 1 in 1", steepKicker, 200, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "powder, flat, tucked from tick 30", z -> 0, 80, 10, tick -> new Input(tick < 30 ? 1 : 0, 0, false, tick >= 30, 0));
			run(level, "powder, up a step of one block", z -> z < 14 ? 0 : 2, 70, 5, tick -> Input.PUSH);
			surface = Blocks.GRASS_BLOCK;
			run(level, "grass, flat: push 60, coast 40, brake", z -> 0, 160, 10, tick -> tick < 60 ? Input.PUSH : tick < 100 ? Input.NONE : Input.BRAKE);
			run(level, "grass, 1 in 2 for 20, then flat for 190", z -> z < 8 ? 0 : z < 48 ? -((z - 8) / 2) * 2 : -40, 400, 20, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "grass, 1 in 4", z -> z < 8 ? 0 : z < 128 ? -((z - 8) / 4) * 2 : -60, 200, 20, tick -> tick < 60 ? Input.PUSH : Input.NONE);
			surface = Blocks.STONE;
			run(level, "stone, 1 in 2, which skis do not slide on", z -> z < 8 ? 0 : z < 48 ? -((z - 8) / 2) * 2 : -40, 80, 8, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			surface = Blocks.SNOW_BLOCK;
			run(level, "climbing 1 in 4 of half blocks", z -> z < 8 ? 0 : (z - 8) / 2, 200, 10, tick -> Input.PUSH);
			// What is kept of a long way down, and what it is good for at the foot of it.
			IntUnaryOperator longWay = z -> z < 8 ? 0 : z < 148 ? -((z - 8) / 2) * 2 : -140;
			run(level, "1 in 2 for 70, then flat", longWay, 225, 5, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "1 in 2 for 70, then flat, braking from tick 172 to 178", longWay, 240, 2,
					tick -> tick < 25 ? Input.PUSH : tick >= 172 && tick < 178 ? Input.BRAKE : Input.NONE);
			run(level, 40, "1 in 2 for 70, then flat, turned 60 at tick 172 and back at 190", longWay, 215, 2,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick >= 172 && tick < 190 ? -60 : 0));
			run(level, "1 in 2 for 40, 10 of flat, and up 1 in 2", z -> z < 8 ? 0 : z < 88 ? -((z - 8) / 2) * 2 : z < 98 ? -80 : -80 + ((z - 98) / 2) * 2, 300, 5,
					tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "1 in 2 for 70, tucked, and standing up on the flat", longWay, 190, 5, tick -> new Input(tick < 25 ? 1 : 0, 0, false, tick >= 25 && tick < 150, 0));
			run(level, "1 in 2 for 70, then flat, into a wall", z -> z < 8 ? 0 : z < 148 ? -((z - 8) / 2) * 2 : z < 175 ? -140 : -134, 200, 2, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			run(level, "1 in 4 of half blocks for 40, then flat", z -> z < 8 ? 0 : z < 168 ? -((z - 8) / 2) : -80, 290, 10, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			stone = 160;
			run(level, "1 in 2 for 70, then flat, which is stone from 160", longWay, 200, 2, tick -> tick < 25 ? Input.PUSH : Input.NONE);
			stone = Integer.MAX_VALUE;
		} catch (RuntimeException e) {
			Ski.LOGGER.error("[probe] failed", e);
		}
		server.halt(false);
	}

	/** Checks the packet relay and landing/view rebase with a real player, before the pistes are built. */
	private static void attitudes(ServerLevel level) {
		ServerPlayer player = new ServerPlayer(level.getServer(), level, new GameProfile(SKIER, "skier"), ClientInformation.createDefault());
		player.getInventory().armor.set(0, new ItemStack(ModItems.SKIS));
		player.setYRot(35);
		player.yRotO = 35;
		RiderState state = RiderState.of(player);
		state.heading = 25;
		state.levelYaw = 70;
		state.attitude.set(Attitude.upright(25));
		Attitude.rotateBody(state.attitude, 25, 0, 0);
		Attitude.rotateBody(state.attitude, 0, 15, 0);
		Attitude.rotateBody(state.attitude, 0, 0, 70);
		state.rememberAttitude(true);
		Quaternionf original = new Quaternionf(state.attitude);
		Quaternionf vanilla = new Quaternionf().rotationY((180 - player.getYRot()) * Mth.DEG_TO_RAD);
		Quaternionf before = state.viewRotation(0.5F, false).mul(vanilla);
		Quaternionf levelBefore = state.viewRotation(0.5F, true).mul(vanilla);
		state.landFacing(player);
		state.rememberAttitude(false);
		vanilla.rotationY((180 - player.getYRot()) * Mth.DEG_TO_RAD);
		for (float partial : new float[] {0, 0.5F, 1}) {
			if (Attitude.difference(before, state.viewRotation(partial, false).mul(vanilla)) > 0.01F
					|| Attitude.difference(levelBefore, state.viewRotation(partial, true).mul(vanilla)) > 0.01F
					|| Attitude.difference(original, state.attitude(partial)) > 0.01F) {
				throw new IllegalStateException("Landing rebase changed the world body/view attitude");
			}
		}
		AttitudePayload relayed = new AttitudePayload(-999, new Quaternionf(original).mul(3)).from(player);
		if (relayed.skier() != player.getId() || Attitude.difference(original, relayed.rotation()) > 0.01F) {
			throw new IllegalStateException("Attitude relay did not replace sender ID and normalize rotation");
		}
		state.skiing = true;
		state.acceptAttitude(relayed.rotation(), relayed.switched());
		state.tick(player);
		if (Attitude.difference(original, state.attitude(1)) > 0.01F) {
			throw new IllegalStateException("Remote player did not draw its received attitude");
		}
		player.getInventory().armor.set(0, ItemStack.EMPTY);
		if (Attitude.difference(Attitude.upright(player.getYRot()), new AttitudePayload(-999, original).from(player).rotation()) > 0.01F) {
			throw new IllegalStateException("A player without skis relayed a trick attitude");
		}
		state.tick(player);
		if (Attitude.difference(Attitude.upright(state.heading), state.attitude(1)) > 0.01F) {
			throw new IllegalStateException("Taking skis off kept a stale remote attitude");
		}
		Ski.LOGGER.info("[probe] attitude checks passed: landing/view continuity, normalized relay, sender ID, remote attitude and removing skis");
	}

	/** Skis that are stepped out of are still where boots go, and are not skied on until stepped back into. */
	private static void stowing(ServerLevel level) {
		ServerPlayer player = new ServerPlayer(level.getServer(), level, new GameProfile(SKIER, "skier"), ClientInformation.createDefault());
		ItemStack skis = new ItemStack(ModItems.SKIS);
		player.getInventory().armor.set(0, skis);
		boolean on = GearItem.wornBy(player);
		GearItem.stow(skis, true);
		boolean off = GearItem.wornBy(player), carried = GearItem.carriedBy(player), changed = !ItemStack.matches(skis, new ItemStack(ModItems.SKIS));
		GearItem.stow(skis, false);
		Ski.LOGGER.info("[probe] stowing: worn {}, stowed: worn {}, carried {}, seen to have changed {}; back on: worn {}, as new {}", on, off, carried, changed,
				GearItem.wornBy(player), ItemStack.matches(skis, new ItemStack(ModItems.SKIS)));
	}

	private static void run(ServerLevel level, String name, IntUnaryOperator halves, int ticks, int every, IntFunction<Input> inputs) {
		run(level, 5, name, halves, ticks, every, inputs);
	}

	/** Exercises real grounded travel under equal constant drive, isolating drag from stored hill energy. */
	private static void tuckSpeed(ServerLevel level) {
		build(level, 5, z -> 0);
		double[] speeds = new double[2];
		for (int tucked = 0; tucked < 2; tucked++) {
			ServerPlayer player = new ServerPlayer(level.getServer(), level, new GameProfile(SKIER, "skier"), ClientInformation.createDefault());
			player.getInventory().armor.set(0, new ItemStack(ModItems.SKIS));
			player.setPos(X + 0.5, Y + 0.2, Z + 20.5);
			player.move(MoverType.SELF, new Vec3(0, -0.5, 0));
			player.setShiftKeyDown(tucked != 0);
			RiderState state = RiderState.of(player);
			state.tick(player);
			for (int tick = 0; tick < 1200; tick++) {
				player.setPos(X + 0.5, player.getY(), Z + 20.5);
				state.store = 0;
				state.radioControlled = true;
				player.setDeltaMovement(0, 0, player.getDeltaMovement().z + 0.02);
				Physics.move(player, state, Vec3.ZERO, false);
				state.tick(player);
				if (state.airborne || !state.skiing || state.tucking != (tucked != 0)) {
					throw new IllegalStateException("Terminal speed probe lost its grounded stance");
				}
			}
			speeds[tucked] = state.speed;
		}
		double ratio = speeds[1] / speeds[0];
		if (!Double.isFinite(ratio) || Math.abs(ratio - 2) > 0.03) {
			throw new IllegalStateException("Tucked terminal speed was not approximately 200%: " + ratio);
		}
		Ski.LOGGER.info("[probe] tuck speed checks passed: standing {}, tucked {}, ratio {}", speeds[0], speeds[1], ratio);
	}

	private static void run(ServerLevel level, int halfWidth, String name, IntUnaryOperator halves, int ticks, int every, IntFunction<Input> inputs) {
		build(level, halfWidth, z -> halves.applyAsInt(z) * 0.5);
		ski(level, name, ticks, every, inputs);
	}

	/** Sends a skier down the piste that there is, and says how that goes. */
	private static void ski(ServerLevel level, String name, int ticks, int every, IntFunction<Input> inputs) {
		ServerPlayer player = new ServerPlayer(level.getServer(), level, new GameProfile(SKIER, "skier"), ClientInformation.createDefault());
		player.getInventory().armor.set(0, new ItemStack(ModItems.SKIS));
		player.setItemInHand(InteractionHand.MAIN_HAND, mainHand.copy());
		player.setItemInHand(InteractionHand.OFF_HAND, offHand.copy());
		player.setPos(X + 0.5, Y + 0.2, Z + 3.5);
		player.setYRot(0);
		player.setDeltaMovement(Vec3.ZERO);
		player.move(MoverType.SELF, new Vec3(0, -0.5, 0));
		RiderState state = RiderState.of(player);
		state.tick(player);

		Ski.LOGGER.info("[probe] ---- {} ----", name);
		Ski.LOGGER.info("[probe] tick      x      z  feet-y  smooth  ground   speed   climb  slope heading state");
		double topSpeed = 0, jolt = 0, lastHeight = state.height, lastRise = 0;
		double offZ = 0, offHeight = 0, offSpeed = 0, offClimb = 0, highest = 0;
		int flying = 0, flights = 0, grounded = 0, aloft = 0, strokes = 0;
		double struckAt = 0;
		Quaternionf shownAttitude = new Quaternionf();
		float overStep = 0, overBreak = 0;
		boolean wasFlying = false;
		for (int tick = 0; tick < ticks; tick++) {
			Input input = inputs.apply(tick);
			player.setYRot(input.yaw());
			player.setShiftKeyDown(input.tuck());
			boolean jump = input.jump() || gathering.test(player.getZ() - Z);
			aloft = state.airborne ? aloft + 1 : 0;
			state.weight = weight.applyAsInt(aloft);
			state.side = side.applyAsInt(aloft);
			state.yaw = yaw.applyAsInt(aloft);
			if (state.skiing) {
				Physics.move(player, state, new Vec3(input.left(), 0, input.forward()), jump);
			}
			float impact = state.impact;
			if (!Float.isFinite(state.attitude.lengthSquared()) || Math.abs(state.attitude.lengthSquared() - 1) > 1.0E-4F) {
				throw new IllegalStateException("Body attitude lost normalization in " + name + " at tick " + tick);
			}
			boolean turning = state.turning(1);
			boolean down = state.crashed || state.landed != 0 || state.rolled != 0 || state.spun != 0;
			if (down || (Math.abs(state.spin) > 0.5F || Math.abs(state.wheeling) > 0.5F || Math.abs(state.yawing) > 0.5F) && tick % 4 == 0) {
				Ski.LOGGER.info("[probe] turn over: tick {}, {} ticks aloft, at {} going {} a tick, sideways at {} going {}, twist {} going {}, tilt {}{}", tick, aloft, String.format("%.0f", state.flip),
						String.format("%.1f", state.spin), String.format("%.0f", state.wheel), String.format("%.1f", state.wheeling),
						String.format("%.0f", state.twist), String.format("%.1f", state.yawing), String.format("%.1f", Attitude.tilt(state.attitude)),
						state.crashed ? ", crashed" : down ? ", landed " + state.landed + " over, " + state.rolled + " sideways, " + state.spun + " round, corked " + state.corked : "");
			}
			state.tick(player);
			if (state.struck) {
				// What each stroke of the poles is worth, where they go on working at speed.
				if (state.surface.stroke > 0 && strokes > 0) {
					Ski.LOGGER.info("[probe] poles: in at tick {} going {}, {} since the last time", tick, String.format("%.3f", state.speed),
							String.format("%+.3f", state.speed - struckAt));
				}
				strokes++;
				struckAt = state.speed;
			}
			if (turning) {
				// What is drawn of a turn over: how far it goes in a tick, and how far its start is from where the last tick left it.
				overStep = Math.max(overStep, Attitude.difference(state.attitude(1), state.attitude(0)));
				overBreak = Math.max(overBreak, Attitude.difference(state.attitude(0), shownAttitude));
			}
			shownAttitude.set(state.attitude(1));

			double heading = state.heading * Mth.DEG_TO_RAD;
			double slope = -state.gradX * Mth.sin((float) heading) + state.gradZ * Mth.cos((float) heading);
			topSpeed = Math.max(topSpeed, state.speed);
			// What the eye feels of the ground: how much the rise of the smooth height changes from tick to tick.
			double rise = state.height - lastHeight;
			grounded = state.airborne ? 0 : grounded + 1;
			if (grounded > 3) {
				jolt = Math.max(jolt, Math.abs(rise - lastRise));
			}
			lastRise = rise;
			lastHeight = state.height;
			if (state.airborne) {
				flying++;
				if (!wasFlying) {
					flights++;
					offZ = player.getZ();
					offHeight = highest = state.height;
					offSpeed = state.speed;
					offClimb = state.climb + Forces.GRAVITY;
				}
				highest = Math.max(highest, state.height);
			} else if (wasFlying) {
				Ski.LOGGER.info("[probe] flight: off at z {} going {} forward and {} up, rose {}, came down {} on and {} lower with {} forward", String.format("%.1f", offZ - Z),
						String.format("%.3f", offSpeed), String.format("%.3f", offClimb), String.format("%.1f", highest - offHeight), String.format("%.1f", player.getZ() - offZ),
						String.format("%.1f", offHeight - state.height), String.format("%.3f", state.speed));
			}
			wasFlying = state.airborne;
			if (tick % every == 0 || impact > 0) {
				Ski.LOGGER.info("[probe] {} {} {} {} {} {} {} {} {} {} {}{}{}{}{}{}{}{}", String.format("%4d", tick), String.format("%6.2f", player.getX() - X), String.format("%6.2f", player.getZ() - Z),
						String.format("%7.2f", player.getY() - Y), String.format("%7.2f", state.height - Y), String.format("%7.2f", state.ground - Y),
						String.format("%7.3f", state.speed), String.format("%7.3f", state.climb), String.format("%6.2f", slope), String.format("%7.1f", state.heading),
						state.airborne ? "air" : state.contact ? "snow" : "light", state.skiing ? "" : " (walking)", state.braking ? " braking" : "",
						impact > 0 ? String.format(" impact %.2f", impact) : "", state.store >= 0.005 ? String.format(" kept %.2f", state.store) : "",
						state.skid >= 0.005 ? String.format(state.drifting ? " slides %.2f" : " slips %.2f", state.skid) : "",
						Math.abs(state.slide) >= 0.005 ? String.format(" sideways %+.2f", state.slide) : "",
						Math.abs(state.held) >= 0.005 ? String.format(" leans %+.0f", Math.toDegrees(Math.atan(state.held / 0.09))) : "");
			}
			if (player.getY() < Y - DEPTH - 20) {
				Ski.LOGGER.info("[probe] fell off the piste");
				break;
			}
		}
		if (overStep > 0) {
			Ski.LOGGER.info("[probe] turn over, as drawn: {} at most in a tick, {} at most between one tick and the next", String.format("%.1f", overStep), String.format("%.1f", overBreak));
		}
		if (strokes > 0) {
			Ski.LOGGER.info("[probe] poles: {} strokes", strokes);
		}
		Ski.LOGGER.info("[probe] {}: top speed {}, {} ticks in the air in {} flights, end x {} z {}, greatest jolt on the snow {}", name,
				String.format("%.3f", topSpeed), flying, flights, String.format("%.2f", player.getX() - X), String.format("%.2f", player.getZ() - Z),
				String.format("%.3f", jolt));
	}

	/**
	 * With {@code -Dski.octant=true} as well, and the octant mod there, which cuts ground into eight parts to a
	 * block: the same hills of whole blocks and of its blocks, one after the other, to see what skis make of the
	 * finer ground. Nothing of that mod is known here but what its blocks are called.
	 */
	private static void octants(ServerLevel level) {
		Block snow = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.fromNamespaceAndPath("octant", "snow_block")).orElse(null);
		if (snow == null || !(snow.getStateDefinition().getProperty("mask") instanceof IntegerProperty mask)) {
			Ski.LOGGER.info("[probe] octants: the mod is not there");
			return;
		}
		// What its blocks are to ski on, by what they are called.
		StringBuilder kinds = new StringBuilder();
		for (String name : new String[] {"snow_block", "packed_ice", "grass_block", "dirt", "stone", "sand", "snow"}) {
			Block block = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.fromNamespaceAndPath("octant", name)).orElse(null);
			if (block == null) {
				kinds.append(' ').append(name).append(" is not there;");
				continue;
			}
			BlockState state = block.defaultBlockState();
			kinds.append(' ').append(name).append(' ').append(Terrain.surface(state));
			if (block.getStateDefinition().getProperty("snow") instanceof BooleanProperty lying) {
				state = state.setValue(lying, true);
				kinds.append(", and with snow on it ").append(Terrain.surface(state)).append(" drawn ").append(Terrain.lying(state)).append(" higher");
			}
			kinds.append(';');
		}
		Ski.LOGGER.info("[probe] octants:{}", kinds);

		IntFunction<Input> pushed = tick -> tick < 25 ? Input.PUSH : Input.NONE;
		String[] made = {"whole blocks", "octants"};
		for (int cut = 0; cut < 2; cut++) {
			boolean fine = cut == 1;
			String of = ", of " + made[cut];
			build(level, 5, snow, mask, fine, (x, z) -> z < 8 ? 0 : z < 58 ? -(z - 8) : -50);
			ski(level, "1 in 1, then flat" + of, 110, 5, pushed);
			build(level, 5, snow, mask, fine, (x, z) -> z < 8 ? 0 : z < 88 ? -(z - 8) / 2 : -40);
			ski(level, "1 in 2, then flat" + of, 160, 5, pushed);
			build(level, 5, snow, mask, fine, (x, z) -> z < 8 ? 0 : -(z - 8) / 3);
			ski(level, "1 in 3" + of, 200, 5, pushed);
			build(level, 5, snow, mask, fine, (x, z) -> z < 8 ? 0 : -(z - 8) / 5);
			ski(level, "1 in 5" + of, 240, 5, pushed);
			build(level, 5, snow, mask, fine, (x, z) -> z < 8 ? 0 : -(z - 8) / 8);
			ski(level, "1 in 8" + of, 300, 10, pushed);
			build(level, 5, snow, mask, fine, (x, z) -> z < 8 ? 0 : -(z - 8) * 0.7);
			ski(level, "7 in 10" + of, 110, 5, pushed);
			// Down a hill that falls away across the way that blocks lie, as most do.
			build(level, 40, snow, mask, fine, (x, z) -> x + z < 8 ? 0 : -(x + z - 8) / Math.sqrt(2) / 2);
			ski(level, "1 in 2 across the corners of the blocks" + of, 85, 5, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, -45));
			build(level, 40, snow, mask, fine, (x, z) -> x + z < 8 ? 0 : -(x + z - 8) / Math.sqrt(2) / 4);
			ski(level, "1 in 4 across the corners of the blocks" + of, 110, 5, tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, -45));
			build(level, 40, snow, mask, fine, (x, z) -> z < 8 ? 0 : -(z - 8) / 2);
			ski(level, "turning across 1 in 2: left at tick 50, right at 80, left at 110" + of, 140, 2,
					tick -> new Input(tick < 25 ? 1 : 0, 0, false, false, tick < 50 ? 0 : tick < 80 ? -70 : tick < 110 ? 70 : -70));
			build(level, 5, snow, mask, fine, (x, z) -> z < 8 ? 0 : -(z - 8) / 2);
			ski(level, "braking on 1 in 2 from tick 60" + of, 160, 5, tick -> tick < 25 ? Input.PUSH : tick < 60 ? Input.NONE : Input.BRAKE);
			build(level, 5, snow, mask, fine, (x, z) -> z < 8 ? 0 : (z - 8) / 4);
			ski(level, "climbing 1 in 4" + of, 200, 10, tick -> Input.PUSH);
			build(level, 5, snow, mask, fine, (x, z) -> z < 8 ? 0 : z < 48 ? -(z - 8) / 2 : z < 60 ? -20 : -20 + (z - 60) / 2);
			ski(level, "down 1 in 2 and up again" + of, 260, 5, pushed);
		}
	}

	/**
	 * Builds a piste of snow as the octant mod would make it of ground that is so high at each place, which is
	 * given by how far it is to the side of the line and along it; or as the game would, of whole blocks.
	 *
	 * <p>That mod looks at the ground in the middle of each quarter of a block, and makes it there as high as
	 * the half of a block that is nearest. Where it rises by less than a block in two, though, it keeps to whole
	 * blocks but for a strip a block wide along where one ends and the next begins.
	 */
	private static void build(ServerLevel level, int halfWidth, Block snow, IntegerProperty mask, boolean fine, DoubleBinaryOperator height) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		double[] high = new double[4];
		for (int z = -3; z < LENGTH; z++) {
			for (int x = -WIDEST; x <= WIDEST; x++) {
				double mean = 0, lowest = Double.POSITIVE_INFINITY;
				for (int quarter = 0; quarter < 4; quarter++) {
					high[quarter] = height.applyAsDouble(x + 0.25 + (quarter & 1) * 0.5, Math.max(0, z + 0.25 + (quarter >> 1) * 0.5));
					mean += high[quarter] / 4;
				}
				double reach = Math.hypot(high[1] + high[3] - high[0] - high[2], high[2] + high[3] - high[0] - high[1]) / 2;
				for (int quarter = 0; quarter < 4; quarter++) {
					double whole = Math.rint(high[quarter]), off = high[quarter] - whole;
					high[quarter] = !fine ? Math.ceil(mean - 1.0E-9) : off > 0.25 ? whole + 1 : off <= -0.25 ? whole
							: reach < 0.25 && Math.abs(off) >= reach ? (off > 0 ? whole + 1 : whole) : whole + 0.5;
					lowest = Math.min(lowest, high[quarter]);
				}
				for (int y = Y - DEPTH - 2; y <= Y + 12; y++) {
					int relative = y - Y, parts = 0;
					for (int quarter = 0; quarter < 4 && Math.abs(x) <= halfWidth && relative >= Math.floor(lowest) - 3; quarter++) {
						// As that mod has them: by whether they are to the east, upper and to the south.
						int lower = quarter & 1 | (quarter >> 1) << 2;
						parts |= (high[quarter] >= relative + 0.5 ? 1 << lower : 0) | (high[quarter] >= relative + 1 ? 1 << (lower | 2) : 0);
					}
					level.setBlock(pos.set(X + x, y, Z + z), parts == 0 ? Blocks.AIR.defaultBlockState() : parts == 0xFF ? Blocks.SNOW_BLOCK.defaultBlockState()
							: snow.defaultBlockState().setValue(mask, parts), Block.UPDATE_CLIENTS);
				}
			}
		}
	}

	/** Where country is built to find ways down: it starts here, a hundred blocks wide, and runs towards positive z. */
	private static final int COUNTRY_X = 2000, COUNTRY_Z = 0;
	private static final int ACROSS = 50, ALONG = 160, LOWEST = -90;
	/** What is wanted of a way that only goes down. */
	private static final Route.Wish DOWN = Route.Wish.down(Route.GENTLE);

	/**
	 * With {@code -Dski.route=true} too, it is ways down that are looked for, and nothing else: over country
	 * built for it, where there is no doubt which way is the best, and then, unless it is {@code built} that
	 * the property is set to, over what the world has. Each is drawn, and then a skier is sent down it who
	 * does nothing but point their skis along it.
	 */
	private static void routes(ServerLevel level) {
		IntBinaryOperator bare = (x, z) -> 0, slope = (x, z) -> z < 8 ? 0 : z < 128 ? -((z - 8) / 2) : -60;
		country(level, "1 in 2 for 120, then flat", slope, bare, Blocks.SNOW_BLOCK);
		to(level, "on that, to 40 across and 100 down it", COUNTRY_X + 0.5, Y, COUNTRY_Z + 2.5, COUNTRY_X + 40.5, COUNTRY_Z + 100.5, true);
		to(level, "on that, from the flat at the foot of it back to the top", COUNTRY_X + 0.5, Y - 60, COUNTRY_Z + 150.5, COUNTRY_X + 0.5, COUNTRY_Z + 2.5, false);
		to(level, "on that, to a place that is off it, 300 across", COUNTRY_X + 0.5, Y, COUNTRY_Z + 2.5, COUNTRY_X + 300.5, COUNTRY_Z + 60.5, false);
		Ground wide = new Ground(COUNTRY_X, COUNTRY_Z + 80, MapAskPayload.HALF_MOST, 1);
		WorldGround.survey(wide, level, Long.MAX_VALUE);
		mapped("that, and what is around it", wide);
		mapSurvey(level, wide);
		country(level, "the same, with a belt of trees across it at 50 that has a gap from x 20 to 27", slope,
				(x, z) -> x >= 20 && x <= 27 ? 0 : z == 50 && Math.floorMod(x, 3) == 0 ? 2 : z >= 49 && z <= 51 ? 1 : 0, Blocks.SNOW_BLOCK);
		to(level, "on that, to 30 across the other way and 100 down it", COUNTRY_X + 0.5, Y, COUNTRY_Z + 2.5, COUNTRY_X - 29.5, COUNTRY_Z + 100.5, true);
		country(level, "the same, bumpy but for where x is under -10", (x, z) -> slope.applyAsInt(x, z) + (x < -10 || z < 8 ? 0 : Math.floorMod(x * 7919 + z * 104729 ^ x * z, 5) / 2 - 1),
				bare, Blocks.SNOW_BLOCK);
		country(level, "a table, with the slope off it only where x is 25 or more", (x, z) -> x >= 25 ? slope.applyAsInt(x, z) : 0, bare, Blocks.SNOW_BLOCK);
		country(level, "flat", bare, bare, Blocks.SNOW_BLOCK);
		country(level, "1 in 1 for 60, then flat", (x, z) -> z < 8 ? 0 : z < 68 ? -(z - 8) : -60, bare, Blocks.SNOW_BLOCK);
		to(level, "on that, to straight below on the flat, 100 along", COUNTRY_X + 0.5, Y, COUNTRY_Z + 2.5, COUNTRY_X + 0.5, COUNTRY_Z + 100.5, true);
		country(level, "2 in 1 for 40, in steps of two, then flat", (x, z) -> z < 8 ? 0 : z < 48 ? -(z - 8) * 2 : -80, bare, Blocks.SNOW_BLOCK);
		country(level, "1 in 1 on the left and 1 in 4 on the right, down to the same", (x, z) -> z < 8 ? 0 : Math.max(-30, x < 0 ? -(z - 8) : -((z - 8) / 4)), bare, Blocks.SNOW_BLOCK);
		country(level, "a gully of 1 in 3 that bends to the right at 60", (x, z) -> z < 8 ? 0 : -((z - 8) / 3) + Math.abs(x - (z < 60 ? 0 : (z - 60) * 3 / 5)) / 2, bare, Blocks.SNOW_BLOCK);
		country(level, "1 in 2 of grass", slope, bare, Blocks.GRASS_BLOCK);
		country(level, "1 in 2 of stone", slope, bare, Blocks.STONE);
		if ("built".equals(System.getProperty("ski.route"))) {
			return;
		}
		wild(level, "snowy slopes", Biomes.SNOWY_SLOPES);
		wild(level, "a grove", Biomes.GROVE);
		wild(level, "jagged peaks", Biomes.JAGGED_PEAKS);

		// A piste built in the sky, over everything, that winds and is longer than can be planned at once at the reach
		// it is followed with. It is no wider than can be made out in cells of four blocks: in larger it is all edge.
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = -6; x <= PISTE; x++) {
			int middle = PISTE_Z + (int) Math.round(PISTE_WINDS * Math.sin(x / 120.0)), top = PISTE_Y - Math.max(0, x) * PISTE_DROPS / PISTE;
			for (int z = middle - PISTE_WIDE; z <= middle + PISTE_WIDE; z++) {
				level.setBlock(pos.set(PISTE_X + x, top - 1, z), Blocks.SNOW_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
				level.setBlock(pos.set(PISTE_X + x, top - 2, z), Blocks.SNOW_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
			}
		}
		far(level, "a piste in the sky, " + PISTE + " long and " + PISTE_DROPS + " down", PISTE_X + 0.5, PISTE_Y, PISTE_Z + 0.5);

		// And from the tops of the highest ground for a long way around, as far as that can be told without going to look:
		// with no more of the world there than a server keeps about a player who cannot see far.
		Guess guess = Guesses.of(level);
		if (guess != null) {
			Ground around = new Ground(0, 0, Route.REACH_MOST, 32);
			around.guess(guess);
			mapped("the country for " + Route.REACH_MOST + " around, as it is told without going to look", around);
			for (int time = 0; time < TOPS; time++) {
				int top = -1;
				for (int cell = 0; cell < around.kind.length; cell++) {
					if (around.kind[cell] == Route.OPEN && Surface.values()[around.surface[cell]].skiable() && (top < 0 || around.height[cell] > around.height[top])) {
						top = cell;
					}
				}
				if (top < 0) {
					break;
				}
				from(level, "a top of things", around.fromX + top % around.side * around.scale + 16 >> 4, around.fromZ + top / around.side * around.scale + 16 >> 4, false);
				// The next is not to be a shoulder of this one.
				for (int cell = 0; cell < around.kind.length; cell++) {
					if (Math.hypot(cell % around.side - top % around.side, cell / around.side - top / around.side) * around.scale < TOPS_APART) {
						around.kind[cell] = Route.UNSEEN;
					}
				}
			}
		}
	}

	/** Builds country of the height given for each block of it, with trees where that is asked for: 2 for a trunk and 1 for its branches. */
	private static void country(ServerLevel level, String name, IntBinaryOperator height, IntBinaryOperator trees, Block ground) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState leaves = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
		for (int x = -ACROSS - 4; x <= ACROSS + 4; x++) {
			for (int z = -12; z <= ALONG + 4; z++) {
				boolean inside = Math.abs(x) <= ACROSS && z >= -8 && z <= ALONG;
				int top = height.applyAsInt(x, z), tree = trees.applyAsInt(x, z);
				for (int y = LOWEST - 4; y <= 16; y++) {
					level.setBlock(pos.set(COUNTRY_X + x, Y + y, COUNTRY_Z + z),
							!inside || y < top - 3 ? Blocks.AIR.defaultBlockState() : y < top ? ground.defaultBlockState()
									: tree == 2 && y < top + 6 ? Blocks.SPRUCE_LOG.defaultBlockState() : tree == 1 && y > top && y < top + 5 ? leaves : Blocks.AIR.defaultBlockState(),
							Block.UPDATE_CLIENTS);
				}
			}
		}
		way(level, name, COUNTRY_X + 0.5, Y + height.applyAsInt(0, 2), COUNTRY_Z + 2.5);
	}

	/** Goes to the nearest of some kind of country that the world has, and looks for the way down from the top of it. */
	private static void wild(ServerLevel level, String name, ResourceKey<Biome> biome) {
		Pair<BlockPos, Holder<Biome>> found = level.findClosestBiome3d(holder -> holder.is(biome), new BlockPos(0, 120, 0), 6400, 32, 64);
		if (found == null) {
			Ski.LOGGER.info("[probe] ---- {}: there is none ----", name);
			return;
		}
		from(level, name, found.getFirst().getX() >> 4, found.getFirst().getZ() >> 4, true);
	}

	/** Looks for the way down from the highest place about a chunk: through what is near, if that is asked for, and then as far as may be. */
	private static void from(ServerLevel level, String name, int chunkX, int chunkZ, boolean near) {
		int chunks = near ? (Route.REACH >> 4) + 4 : 5;
		for (int x = chunkX - chunks; x <= chunkX + chunks; x++) {
			for (int z = chunkZ - chunks; z <= chunkZ + chunks; z++) {
				level.getChunk(x, z);
			}
		}
		// From the highest place around that is open and that skis slide on.
		Ground country = new Ground(chunkX << 4, chunkZ << 4, Route.REACH, 1);
		WorldGround.survey(country, level, Long.MAX_VALUE);
		int startX = 0, startZ = 0;
		float startY = Float.NEGATIVE_INFINITY;
		for (int x = (chunkX << 4) - 40; x <= (chunkX << 4) + 40; x++) {
			for (int z = (chunkZ << 4) - 40; z <= (chunkZ << 4) + 40; z++) {
				int cell = country.at(x, z);
				if (country.kind[cell] == Route.OPEN && country.height[cell] > startY && Surface.values()[country.surface[cell]].skiable()) {
					startX = x;
					startY = country.height[cell];
					startZ = z;
				}
			}
		}
		if (near) {
			way(level, name + " at " + startX + " " + startY + " " + startZ, startX + 0.5, startY, startZ + 0.5);
		}
		far(level, name + " at " + startX + " " + startY + " " + startZ, startX + 0.5, startY, startZ + 0.5);
	}

	/** The way down from a place as a server plans it, and as the client that asked for it then has it. */
	private static Route planned(ServerLevel level, double x, double y, double z, int reach) {
		Ground country = Ground.far(x, z, reach);
		WorldGround.survey(country, level, Long.MAX_VALUE);
		Guess guess = Guesses.of(level);
		if (guess != null) {
			country.guess(guess);
		}
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		WayPayload.CODEC.encode(buffer, WayPayload.of(RouteFinder.find(country, x, y, z, 0, null, DOWN)));
		return WayPayload.CODEC.decode(buffer).route();
	}

	/**
	 * Plans ways down from a place that go further than the country is there to be seen, and then goes down one
	 * as a player would be led down it: from each place to near the end of what could be looked at from there,
	 * with more of the world there to be seen at each.
	 */
	private static void far(ServerLevel level, String name, double x, double y, double z) {
		Ski.LOGGER.info("[probe] ---- way down, planned: {} ----", name);
		Guess guess = Guesses.of(level);
		Route direct = null;
		for (int reach : new int[] {512, 1024, 2048, 4096}) {
			long before = System.nanoTime();
			Ground country = Ground.far(x, z, reach);
			WorldGround.survey(country, level, Long.MAX_VALUE);
			long surveyed = System.nanoTime();
			int seen = 0, unknown = 0;
			for (byte kind : country.kind) {
				seen += kind != Route.UNSEEN ? 1 : 0;
			}
			if (guess != null) {
				country.guess(guess);
			}
			long guessed = System.nanoTime();
			for (byte kind : country.kind) {
				unknown += kind == Route.UNSEEN ? 1 : 0;
			}
			Route plan = RouteFinder.find(country, x, y, z, 0, null, DOWN);
			long found = System.nanoTime();
			if (reach == FAR) {
				direct = plan;
			}
			Ski.LOGGER.info("[probe] as far as {}: {} cells of {} blocks, {} seen in {} ms, {} guessed at in {} ms, {} unknown; the way found in {} ms: {}", reach, country.kind.length,
					country.scale, seen, String.format("%.1f", (surveyed - before) / 1.0E6), country.kind.length - seen - unknown, String.format("%.1f", (guessed - surveyed) / 1.0E6), unknown,
					String.format("%.1f", (found - guessed) / 1.0E6), plan == null ? "there is none"
							: String.format("drops %.1f in %.1f blocks, to %.1f %.1f from the start", plan.drop, plan.length, plan.x[plan.size - 1] - x, plan.z[plan.size - 1] - z));
		}

		// As a server that has a game to run meanwhile plans it: a little of the country at a time, and the rest elsewhere.
		ArrayDeque<Runnable> later = new ArrayDeque<>();
		long began = System.nanoTime();
		CompletableFuture<Route> planning = Planner.plan(level, x, y, z, 0, FAR, DOWN, later::add);
		int looks = 1;
		while (!planning.isDone()) {
			Runnable next = later.poll();
			if (next != null) {
				next.run();
				looks++;
			} else {
				Thread.onSpinWait();
			}
		}
		Route same = planning.join();
		boolean agrees = (same == null) == (direct == null);
		for (int i = 0; agrees && direct != null && i < direct.size; i++) {
			agrees = same.size == direct.size && same.x[i] == direct.x[i] && same.z[i] == direct.z[i];
		}
		Ski.LOGGER.info("[probe] a little at a time: {} looks, {} ms in all, and it comes to {}", looks, String.format("%.1f", (System.nanoTime() - began) / 1.0E6), agrees ? "the same" : "SOMETHING ELSE");
		if (direct == null) {
			return;
		}

		// As the client is sent it.
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		WayPayload.CODEC.encode(buffer, WayPayload.of(direct));
		int bytes = buffer.readableBytes();
		Route first = WayPayload.CODEC.decode(buffer).route();
		double apart = 0;
		for (int i = 0; i < direct.size; i++) {
			int nearest = first.nearest(direct.x[i], direct.z[i], Math.max(0, i - 8), Math.min(first.size - 1, i + 8));
			apart = Math.max(apart, Math.hypot(first.x[nearest] - direct.x[i], first.z[nearest] - direct.z[i]));
		}
		Ski.LOGGER.info("[probe] sent in {} bytes: {} points of {}, drops {} in {} blocks, {} from what was planned at most", bytes, first.size, direct.size,
				String.format("%.1f", first.drop), String.format("%.1f", first.length), String.format("%.2f", apart));

		// And followed.
		double atX = x, atY = y, atZ = z, askedX = x, askedZ = z;
		Route plan = first, route = null;
		int hops = 0, asks = 1, mislaid = 0, longest = 0;
		boolean lost = false;
		began = System.nanoTime();
		Ski.LOGGER.info("[probe] hop     x       y     z   seen points   drop length");
		for (; hops < HOPS && System.nanoTime() - began < HOPPING; hops++) {
			for (int chunkX = (Mth.floor(atX) >> 4) - (Route.REACH >> 4) - 1; chunkX <= (Mth.floor(atX) >> 4) + (Route.REACH >> 4) + 1; chunkX++) {
				for (int chunkZ = (Mth.floor(atZ) >> 4) - (Route.REACH >> 4) - 1; chunkZ <= (Mth.floor(atZ) >> 4) + (Route.REACH >> 4) + 1; chunkZ++) {
					level.getChunk(chunkX, chunkZ);
				}
			}
			long before = System.nanoTime();
			Search search = new Search(atX, atY, atZ, 0, FAR, plan, DOWN);
			while (!search.look(level, 1_000_000_000L)) {
				Thread.onSpinWait();
			}
			Route found = search.route();
			longest = Math.max(longest, (int) ((System.nanoTime() - before) / 1_000_000));
			Ski.LOGGER.info("[probe] {} {} {} {} {}", String.format("%3d", hops), String.format("%5.0f %7.1f %5.0f", atX, atY, atZ),
					found == null ? "  there is none" : String.format("%6d %6d %6.1f %6.1f", found.seen, found.size, found.drop, found.length),
					plan == null ? "with no plan" : found == null ? "" : found.lost ? "and the plan cannot be gone by" : found.seen < found.size ? "" : "and the plan ends in sight",
					"");
			if (found != null) {
				int poled = 0;
				float low = found.ground[0], high = found.ground[0];
				StringBuilder heights = new StringBuilder();
				for (int i = 0; i < found.size; i++) {
					poled += i > 0 && i < found.seen && found.speed[i] == 0 ? 1 : 0;
					low = Math.min(low, found.ground[i]);
					high = Math.max(high, found.ground[i]);
					if (i % 12 == 0) {
						heights.append(i == found.seen / 12 * 12 + 12 ? " | " : " ").append(Math.round(found.ground[i])).append(found.speed[i] == 0 ? "+" : "");
					}
				}
				Ski.LOGGER.info("[probe]       {} poled or walked of what was seen, from {} to {}:{}", poled, low, high, heights);
			}
			if (plan != null && (found == null || found.lost)) {
				plan = null;
				lost = true;
				mislaid++;
			}
			if (found == null) {
				break;
			}
			route = found;
			int end = found.seen < found.size ? found.seen : found.size, to = Math.max(end - 48, Math.min(end - 1, 16));
			if (found.seen == found.size && end - 48 < 8) {
				// The end of it is in sight, and there is nothing beyond.
				atX = found.x[found.size - 1];
				atY = found.ground[found.size - 1];
				atZ = found.z[found.size - 1];
				hops++;
				break;
			}
			atX = found.x[to];
			atY = found.ground[to];
			atZ = found.z[to];
			double moved = Math.hypot(atX - askedX, atZ - askedZ);
			if (lost && moved >= 48 || moved >= FAR / 4 && (plan == null || found.size - to < FAR / 2)) {
				plan = planned(level, atX, atY, atZ, FAR);
				askedX = atX;
				askedZ = atZ;
				lost = false;
				asks++;
			}
		}
		Ski.LOGGER.info("[probe] led: {} hops to {} {} {}, which is {} down and {} away from the start; planned {} times, {} of them not to be gone by; the longest look {} ms; {} s",
				hops, String.format("%.0f", atX), String.format("%.1f", atY), String.format("%.0f", atZ), String.format("%.1f", y - atY), String.format("%.0f", Math.hypot(atX - x, atZ - z)),
				asks, mislaid, longest, (System.nanoTime() - began) / 1_000_000_000);

		// How near the first plan was to the ground that has since turned out to be under it.
		double sum = 0, off = 0, most = 0;
		int there = 0;
		for (int i = 0; i < first.size; i++) {
			float real = WorldGround.height(level, first.x[i], first.z[i]);
			if (!Float.isNaN(real)) {
				sum += first.ground[i] - real;
				off += Math.abs(first.ground[i] - real);
				most = Math.max(most, Math.abs(first.ground[i] - real));
				there++;
			}
		}
		Ski.LOGGER.info("[probe] the ground is there now under {} points of the {} first planned: it was taken to be {} higher than it is, taken all in all, {} off, and {} at most", there, first.size,
				String.format("%.1f", sum / Math.max(1, there)), String.format("%.1f", off / Math.max(1, there)), String.format("%.1f", most));
	}

	private static void way(ServerLevel level, String name, double x, double y, double z) {
		Route route = null;
		Ground country = null;
		long survey = 0, search = 0;
		// A few times over, for the time that it takes once it has been done before.
		for (int time = 0; time < 4; time++) {
			long before = System.nanoTime();
			country = new Ground(Mth.floor(x), Mth.floor(z), Route.REACH, 1);
			WorldGround.survey(country, level, Long.MAX_VALUE);
			long between = System.nanoTime();
			route = RouteFinder.find(country, x, y, z, 0, null, DOWN);
			survey = between - before;
			search = System.nanoTime() - between;
		}
		// And as a game that is being played finds it: a little of the country at a time, and the rest elsewhere.
		Search piecemeal = new Search(x, y, z, 0, Route.REACH, null, DOWN);
		int looks = 1;
		long began = System.nanoTime(), longest = 0;
		for (long before = began; !piecemeal.look(level, 2_000_000); looks++) {
			long now = System.nanoTime();
			longest = Math.max(longest, now - before);
			before = now;
			Thread.onSpinWait();
		}
		Route same = piecemeal.route();
		boolean agrees = (same == null) == (route == null);
		for (int i = 0; agrees && route != null && i < route.size; i++) {
			agrees = same.size == route.size && same.x[i] == route.x[i] && same.z[i] == route.z[i];
		}
		Ski.LOGGER.info("[probe] ---- way down: {} ----", name);
		Ski.LOGGER.info("[probe] a little at a time: {} looks over {} ms, the longest {} ms, and it comes to {}", looks, String.format("%.1f", (System.nanoTime() - began) / 1.0E6),
				String.format("%.1f", longest / 1.0E6), agrees ? "the same" : "SOMETHING ELSE");
		Ski.LOGGER.info("[probe] looked at the country in {} ms and for the way in {} ms", String.format("%.1f", survey / 1.0E6), String.format("%.1f", search / 1.0E6));
		if (route == null) {
			Ski.LOGGER.info("[probe] there is none");
			return;
		}
		float steepest = 0, fastest = 0;
		int poled = 0, steep = 0, steeper = 0;
		for (int i = 1; i < route.size; i++) {
			steepest = Math.max(steepest, route.slope[i]);
			fastest = Math.max(fastest, route.speed[i]);
			poled += route.speed[i] == 0 ? 1 : 0;
			steep += route.slope[i] > 0.4F ? 1 : 0;
			steeper += route.slope[i] > 0.7F ? 1 : 0;
		}
		Ski.LOGGER.info("[probe] drops {} in {} blocks, to {} {} from the start; steepest {}, fastest {}, {} points of {} poled or walked", String.format("%.1f", route.drop),
				String.format("%.1f", route.length), String.format("%.1f", route.x[route.size - 1] - x), String.format("%.1f", route.z[route.size - 1] - z),
				String.format("%.2f", steepest), String.format("%.2f", fastest), poled, route.size);
		Ski.LOGGER.info("[probe] {} of its points drop more than 0.4 for a block along, and {} more than 0.7", steep, steeper);

		drawn(country, route, x, z);
		followed(level, route);
	}

	/** Draws a way from above: a figure for the height of the ground, a letter where skis do not slide on it, and # for the way. */
	private static void drawn(Ground country, Route route, double x, double z) {
		int fromX = Integer.MAX_VALUE, toX = Integer.MIN_VALUE, fromZ = Integer.MAX_VALUE, toZ = Integer.MIN_VALUE;
		for (int i = 0; i < route.size; i++) {
			fromX = Math.min(fromX, Mth.floor(route.x[i]) - 12);
			toX = Math.max(toX, Mth.floor(route.x[i]) + 12);
			fromZ = Math.min(fromZ, Mth.floor(route.z[i]) - 6);
			toZ = Math.max(toZ, Mth.floor(route.z[i]) + 6);
		}
		int stepX = Math.max(1, (toX - fromX + 140) / 140), stepZ = 2 * stepX;
		Ski.LOGGER.info("[probe] x {} to {} across by {}, z {} to {} down by {}; a figure is {} blocks of height", fromX - Mth.floor(x), toX - Mth.floor(x), stepX,
				fromZ - Mth.floor(z), toZ - Mth.floor(z), stepZ, 2);
		for (int rowZ = fromZ; rowZ <= toZ; rowZ += stepZ) {
			StringBuilder row = new StringBuilder();
			for (int rowX = fromX; rowX <= toX; rowX += stepX) {
				char drawn = ' ';
				int cell = country.at(rowX, rowZ);
				if (rowX >= country.fromX && rowZ >= country.fromZ && rowX < country.fromX + country.side && rowZ < country.fromZ + country.side && country.kind[cell] != Route.UNSEEN) {
					int figure = Math.floorMod(Mth.floor(country.height[cell] / 2), 10);
					drawn = country.kind[cell] == Route.TREE ? 'T' : country.kind[cell] == Route.WET ? '~'
							: (char) ((Surface.values()[country.surface[cell]].skiable() ? '0' : 'a') + figure);
				}
				for (int i = 0; i < route.size; i++) {
					if (route.x[i] >= rowX && route.x[i] < rowX + stepX && route.z[i] >= rowZ && route.z[i] < rowZ + stepZ) {
						drawn = i == 0 ? 'S' : i == route.size - 1 ? 'E' : drawn == 'S' || drawn == 'E' ? drawn : route.speed[i] == 0 ? '+' : '#';
					}
				}
				row.append(drawn);
			}
			Ski.LOGGER.info("[probe] {}", row);
		}
	}

	/** Sends a skier along a way who does nothing but point their skis along it. */
	private static void followed(ServerLevel level, Route route) {
		ServerPlayer player = new ServerPlayer(level.getServer(), level, new GameProfile(SKIER, "skier"), ClientInformation.createDefault());
		player.getInventory().armor.set(0, new ItemStack(ModItems.SKIS));
		player.setPos(route.x[0], route.ground[0] + 0.2, route.z[0]);
		player.setDeltaMovement(Vec3.ZERO);
		player.move(MoverType.SELF, new Vec3(0, -0.5, 0));
		RiderState state = RiderState.of(player);
		state.tick(player);
		int at = 0, since = 0, carried = 0, flying = 0, crashes = 0, tick = 0;
		double topSpeed = 0, astray = 0;
		Ski.LOGGER.info("[probe] tick point   off  feet-y   speed expected state");
		for (; tick < 4000 && at < route.size - 2 && since < 200; tick++) {
			int nearest = at;
			for (int i = at; i <= Math.min(route.size - 1, at + 20); i++) {
				if (Math.hypot(route.x[i] - player.getX(), route.z[i] - player.getZ()) < Math.hypot(route.x[nearest] - player.getX(), route.z[nearest] - player.getZ())) {
					nearest = i;
				}
			}
			since = nearest > at ? 0 : since + 1;
			at = nearest;
			double off = Math.hypot(route.x[at] - player.getX(), route.z[at] - player.getZ());
			astray = Math.max(astray, off);
			int aim = Math.min(route.size - 1, at + 5 + (int) (state.speed * 6));
			player.setYRot((float) (Mth.atan2(player.getX() - route.x[aim], route.z[aim] - player.getZ()) * Mth.RAD_TO_DEG));
			if (state.skiing) {
				try {
					Physics.move(player, state, new Vec3(0, 0, state.speed < 0.3 ? 1 : 0), false);
				} catch (RuntimeException e) {
					// Something in the way that has a word to say to whoever touches it, and nobody is at the other end.
					Ski.LOGGER.info("[probe] ran into something that a skier with no client cannot: {}", String.valueOf(e.getCause()));
					break;
				}
			} else {
				// Carried on to the next point, as they would walk it.
				at = Math.min(route.size - 1, at + 1);
				since = 0;
				player.setPos(route.x[at], route.ground[at] + 0.2, route.z[at]);
				player.setDeltaMovement(Vec3.ZERO);
				player.move(MoverType.SELF, new Vec3(0, -0.5, 0));
				carried++;
			}
			crashes += state.crashed ? 1 : 0;
			state.tick(player);
			flying += state.airborne ? 1 : 0;
			topSpeed = Math.max(topSpeed, state.speed);
			if (tick % 20 == 0) {
				Ski.LOGGER.info("[probe] {} {} {} {} {} {} {}", String.format("%4d", tick), String.format("%5d", at), String.format("%5.1f", off), String.format("%7.2f", player.getY()),
						String.format("%7.3f", state.speed), String.format("%8.3f", route.speed[at]), state.airborne ? "air" : state.skiing ? "snow" : "walking");
			}
		}
		Ski.LOGGER.info("[probe] followed: {} after {} ticks at point {} of {}, top speed {}, {} ticks in the air, {} crashes, {} ticks carried, {} off the way at most",
				at >= route.size - 2 ? "got there" : since >= 200 ? "stuck" : "out of time", tick, at, route.size, String.format("%.3f", topSpeed), flying, crashes, carried,
				String.format("%.1f", astray));
	}

	/** Looks for the way from a place to another that was picked out, which need not be down from it, and sends a skier along it if that is asked for. */
	private static void to(ServerLevel level, String name, double x, double y, double z, double toX, double toZ, boolean follow) {
		Ground country = new Ground(Mth.floor(x), Mth.floor(z), Route.REACH, 1);
		WorldGround.survey(country, level, Long.MAX_VALUE);
		long before = System.nanoTime();
		Route route = RouteFinder.find(country, x, y, z, 0, null, Route.Wish.to(Route.GENTLE, toX, toZ));
		Ski.LOGGER.info("[probe] ---- way to a place: {} ----", name);
		Ski.LOGGER.info("[probe] looked for the way in {} ms", String.format("%.1f", (System.nanoTime() - before) / 1.0E6));
		if (route == null) {
			Ski.LOGGER.info("[probe] there is none");
			return;
		}
		float steepest = 0, climbs = 0;
		int poled = 0, steep = 0, steeper = 0;
		for (int i = 1; i < route.size; i++) {
			steepest = Math.max(steepest, route.slope[i]);
			climbs += Math.max(0, route.ground[i] - route.ground[i - 1]);
			poled += route.speed[i] == 0 ? 1 : 0;
			steep += route.slope[i] > 0.4F ? 1 : 0;
			steeper += route.slope[i] > 0.7F ? 1 : 0;
		}
		Ski.LOGGER.info("[probe] drops {} in {} blocks and climbs {} on the way, to {} from the place; steepest {}, {} points of {} poled or walked", String.format("%.1f", route.drop),
				String.format("%.1f", route.length), String.format("%.1f", climbs), String.format("%.1f", Math.hypot(route.x[route.size - 1] - toX, route.z[route.size - 1] - toZ)),
				String.format("%.2f", steepest), poled, route.size);
		Ski.LOGGER.info("[probe] {} of its points drop more than 0.4 for a block along, and {} more than 0.7", steep, steeper);
		drawn(country, route, x, z);
		if (follow) {
			followed(level, route);
		}
	}

	/** Verify sliced sampling and that prediction preserves the actual observations. */
	private static void mapSurvey(ServerLevel level, Ground country) {
		ObservationBenchmark.verify(level, country);
		MapAskPayload asked = new MapAskPayload(country.fromX + country.side / 2 * country.scale + country.scale / 2,
				country.fromZ + country.side / 2 * country.scale + country.scale / 2, country.scale, country.side / 2);
		MapSurvey survey = new MapSurvey(asked);
		long began = System.nanoTime(), longest = 0;
		int slices = 0;
		boolean done;
		do {
			long before = System.nanoTime();
			done = survey.look(level, 1_500_000L);
			longest = Math.max(longest, System.nanoTime() - before);
			slices++;
		} while (!done);
		MapPayload actual = survey.map(), expected = MapPayload.of(country);
		if (!java.util.Arrays.equals(actual.height(), expected.height()) || !java.util.Arrays.equals(actual.land(), expected.land())) {
			throw new IllegalStateException("Sliced map sampling differs from the full survey");
		}
		Ski.LOGGER.info("[probe] sliced map: {} slices, {} ms total, {} ms longest; identical to full survey", slices,
				String.format("%.2f", (System.nanoTime() - began) / 1e6), String.format("%.2f", longest / 1e6));
		ArrayDeque<Runnable> later = new ArrayDeque<>();
		CompletableFuture<MapPayload> future = MapSurvey.make(level, asked, later::add, asked.x(), asked.z());
		while (!future.isDone()) {
			Runnable task = later.poll();
			if (task != null) task.run();
			else Thread.onSpinWait();
		}
		MapPayload predicted = future.join();
		int seen = 0, guessed = 0;
		for (int cell = 0; cell < actual.land().length; cell++) {
			if (actual.seen(cell)) {
				if (!predicted.observed(cell) || actual.height()[cell] != predicted.height()[cell] || actual.land()[cell] != predicted.land()[cell]) {
					throw new IllegalStateException("Prediction replaced observed map ground");
				}
				seen++;
			} else if (predicted.seen(cell)) {
				if (predicted.observed(cell)) throw new IllegalStateException("Prediction marked as observed");
				guessed++;
			}
		}
		Ski.LOGGER.info("[probe] asynchronous map: {} observed cells preserved, {} predicted cells marked separately", seen, guessed);
	}

	/** The map of a country as a player who asked for it is sent it, and has it. */
	private static void mapped(String name, Ground country) {
		MapPayload map = MapPayload.of(country);
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		MapPayload.CODEC.encode(buffer, map);
		int bytes = buffer.readableBytes(), seen = 0, wet = 0, trees = 0, unlike = 0;
		MapPayload had = MapPayload.CODEC.decode(buffer);
		float worst = 0;
		for (int cell = 0; cell < country.kind.length; cell++) {
			boolean there = country.kind[cell] != Route.UNSEEN;
			unlike += had.seen(cell) != there || had.land()[cell] != map.land()[cell] || there && had.surface(cell).ordinal() != country.surface[cell] ? 1 : 0;
			if (there) {
				seen++;
				wet += had.wet(cell) ? 1 : 0;
				trees += had.trees(cell) ? 1 : 0;
				worst = Math.max(worst, Math.abs(had.height(cell) - country.height[cell]));
			}
		}
		Ski.LOGGER.info("[probe] ---- map: {} ----", name);
		Ski.LOGGER.info("[probe] {} cells to a side of {} blocks, from {} {}, sent in {} bytes with {} left over; {} seen, {} of them water and {} with trees; {} come out other than they went in, and a height {} out at most",
				had.side(), had.scale(), had.fromX(), had.fromZ(), bytes, buffer.readableBytes(), seen, wet, trees, unlike, String.format("%.2f", worst));
	}

	/** Builds a piste of snow, of the height given for each block along it, in the place of whatever is there. */
	private static void build(ServerLevel level, int halfWidth, IntToDoubleFunction height) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int z = -3; z < LENGTH; z++) {
			double top = height.applyAsDouble(Math.max(0, z));
			int whole = Mth.floor(top + 1.0E-6);
			boolean half = top - whole > 0.25;
			for (int x = -Math.max(halfWidth, WIDEST); x <= Math.max(halfWidth, WIDEST); x++) {
				for (int y = Y - DEPTH - 2; y <= Y + 12; y++) {
					int relative = y - Y;
					level.setBlock(pos.set(X + x, y, Z + z),
							Math.abs(x) > halfWidth ? Blocks.AIR.defaultBlockState()
									: z == pillar && x == 2 && relative >= whole && relative < whole + 4 ? Blocks.SPRUCE_LOG.defaultBlockState()
									: relative < whole && relative >= whole - 3 ? (z >= stone ? Blocks.STONE : surface).defaultBlockState()
									: relative == whole && half ? Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 4) : Blocks.AIR.defaultBlockState(),
							Block.UPDATE_CLIENTS);
				}
			}
		}
	}
}
