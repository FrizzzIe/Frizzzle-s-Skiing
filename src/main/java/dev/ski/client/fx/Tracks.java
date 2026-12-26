package dev.ski.client.fx;

import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

import com.mojang.blaze3d.vertex.VertexConsumer;

import dev.ski.compat.microvoxel.DeepSnow;
import dev.ski.Ski;
import dev.ski.core.terrain.Surface;
import dev.ski.rider.Gear;
import dev.ski.rider.RiderState;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The tracks that skis leave in snow: two lines where they ran straight, and all of the width that they
 * scraped where they were slid on sideways, or braked with, or ran deep. A board leaves the one band that it
 * is wide, the line that its edge cuts where it was leant over on that, and all of its length where it was put
 * across. Along the sides of each groove is the snow that was pushed up out of it, a low rim of the snow's own
 * picture that is lit by the sun on the one side and not on the other; which is what makes the groove look as if
 * it were pressed in, though it lies flat on the snow. In the deep snow of the octant mod the groove is a trench,
 * and what is along its sides a bank as high as the trench is deep, rounded over, which is laid on ahead as far as
 * the tips of the skis: so the skier is seen to go along down in it, and nothing of the world is changed for it.
 *
 * <p>A track is laid a stretch at a time behind the skier, each stretch joined to the last, and lies flat on
 * the snow that is seen there. Where that is not all of a height, the stretch is cut along the sides of the
 * blocks under it, and each piece of it lies on its own; and where a block is not all of a height, as one of
 * the octant mod's may be in each of its sixteen quarter-block columns, along the sides of those. A piece does nothing from
 * then on but grow old: it is a picture drawn once to the tick it was laid in. It is gone when its time is up,
 * when the snow under it is no longer what it was, or when it is too far off to be seen; and like the snow
 * that is thrown, it is this client's own, and there is less of it the less the player wants of particles.
 */
public final class Tracks {
	private static final ResourceLocation RUN = Ski.id("snow_track"), SCRAPED = Ski.id("snow_scrape"), BOARD_RUN = Ski.id("snow_board"), BOARD_CUT = Ski.id("snow_edge");

	/** A stretch of track is this long at the least, in blocks: a skier who goes slowly lays one in several ticks. */
	private static final double STRETCH = 0.6;
	/** A skier who is further on in a tick than this was put there, and left no track on the way. */
	private static final double PUT = 3;
	/**
	 * How wide the two skis are together, and how long, which is how wide they scrape when they go sideways
	 * altogether; how wide a snowplough is and a trench in deep snow; and the widest that a track gets.
	 */
	private static final double PAIR = 0.5, SKIS = 1.5, PLOUGHED = 1.2, TRENCH = 0.7, WIDEST = 1.8;
	/** How wide a board is, and how long, and how wide the trench is that it leaves in deep snow. */
	private static final double BOARD = 0.42, BOARD_LONG = 1.7, BOARD_TRENCH = 0.6;
	/** How much of the way to as wide as the skis now push through deep snow its trench gets in a tick. */
	private static final double WIDENS = 0.5;
	/** How much wider than all of the above a track is in deep snow, as more is pushed aside there. */
	private static final double DEEP_WIDER = 1.2;
	/**
	 * A board that is leant over runs on the one edge of it, and what that cuts is no wider than this: all of
	 * the way there from {@link #CARVED} degrees of lean on, and none of it up to {@link #FLAT}.
	 */
	private static final double CUT = 0.1;
	private static final float FLAT = 5, CARVED = 22;
	/** Skis that go sideways by less than this much of the way that they go leave two clean lines. */
	private static final double CLEAN = 0.12;
	/** How far over the snow a track is drawn, not to be in it: as far as the game draws a shadow. */
	private static final float OVER = 1 / 64F;
	/**
	 * How far the top of a rim is over the track beside it, on a piste and in deep snow, and how wide a rim is at
	 * the most there. Neither is much: a rim is there to be lit on its two sides, and so to show what is between.
	 */
	private static final double RIM = 1 / 64.0, RIM_DEEP = 1 / 20.0, RIM_WIDE = 0.07, RIM_WIDE_DEEP = 0.16;
	/**
	 * In the octant mod's deep snow: how high the bank of a trench is for how deep the trench is that the skis are
	 * in, and the highest that it is; and how wide it is, of itself and for how high it is.
	 */
	private static final double BANK = 0.4, BANK_MOST = 0.3, BANK_WIDE = 0.18, BANK_SPREAD = 1.1;

	/**
	 * How far on ahead of the feet a trench in that deep snow is laid, in blocks: as far as the tips of the skis, so
	 * that it is under all of them though it is laid a stretch at a time.
	 */
	private static final double AHEAD = 0.9;
	/** How far over the snow the foot of a rim is drawn away from its track, not to be in the snow. */
	private static final double FOOT = 1 / 256.0;
	/** The most blocks that a stretch may lie over. */
	private static final int UNDER = 16;
	/** Less of a block than this is not worth a piece of its own. */
	private static final double SLIVER = 0.004;

	/** How long a track stays where all the snow is wanted that there is by default, in ticks, and for how many of them at the last it fades. */
	private static final int STAYS = 2400, FADES = 200;
	/** How much of what it is drawn with shows on a piste, and in deep snow. */
	private static final float THICK = 0.8F, THICK_DEEP = 1;
	/** Under this much nothing of a track is thick enough for the game to draw. */
	private static final float SHOWS = 0.2F;
	/** Up to this far from the eye all of a track is seen, and from this far on none of it; and one that is this far off is done away with. */
	private static final float NEAR = 48, SEEN = 96, GONE = 128;
	/** A piece looks at whether it is still to be there once in this many ticks and one: a power of two less one. */
	private static final int LOOKS = 31;

	private static final Map<Player, Trail> TRAILS = new WeakHashMap<>();
	private static final BlockPos.MutableBlockPos AT = new BlockPos.MutableBlockPos();
	private static final int STRIDE = TrackRims.STRIDE;
	/**
	 * What is being laid, a stretch or the bands of the rims along it, and the way that each band faces; each of
	 * four corners of where it is in the world, where in the picture, and how far over the snow. A stretch is
	 * kept apart as well while its rims are made.
	 */
	private static final double[] LAID = new double[TrackRims.BANDS * 4 * STRIDE], FACES = new double[TrackRims.BANDS * 3], WHOLE = new double[4 * STRIDE];
	private static int laid;
	/** A piece cut from one of what is laid, with what a cut is made from; and the pieces of all of it that are over the same snow. */
	private static final double[] PIECE = new double[STRIDE * 12], OTHER = new double[STRIDE * 12], GATHERED = new double[TrackRims.BANDS * STRIDE * 12];
	/** How many corners each of the gathered pieces has, and which of what was laid it is of. */
	private static final int[] SIZES = new int[TrackRims.BANDS], WHICH = new int[TrackRims.BANDS];
	private static final TrackSurface SURFACE = new TrackSurface();
	/** Where the light is that rims are lit by, worked out once in a frame: see {@link TrackRims#light}. */
	private static final float[] LIGHT = new float[4];
	private static long lightTick = Long.MIN_VALUE;
	private static float lightPartial = Float.NaN;

	private Tracks() {
	}

	/** Clears per-player trail state on disconnect. */
	public static void reset() {
		TRAILS.clear();
		lightTick = Long.MIN_VALUE;
		lightPartial = Float.NaN;
	}

	/** Where a skier's track has got to. */
	private static final class Trail {
		/** The tick of theirs that they were last seen to slide on snow in. */
		int tick;
		/** Where the last stretch ends, and its two corners there. */
		double x, z, leftX, leftZ, rightX, rightZ;
		/** How wide it is there; nothing if there is none to go on from. */
		double wide;
		/** How far the skis have gone sideways since, and whether they have braked. */
		double slid;
		boolean braked;
		/** Where the trench that Microvoxel draws got to, if it draws one, and how wide it is there. */
		double dugX, dugZ, trench;
		boolean dug;
	}

	/** Lays what there is to lay of the track of a skier who slides on snow, from where they are on top of it. */
	public static void on(Player player, RiderState state, Surface surface, double x, double y, double z) {
		Minecraft minecraft = Minecraft.getInstance();
		double share = SnowSpray.share();
		if (share <= 0 || surface == Surface.ICE || !(player.level() instanceof ClientLevel level)
				|| !(minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_PARTICLES) instanceof TextureAtlas sheet)
				|| minecraft.gameRenderer.getMainCamera().getPosition().distanceToSqr(x, y, z) > SEEN * SEEN) {
			return;
		}
		Trail trail = TRAILS.computeIfAbsent(player, whose -> new Trail());
		double stepX = x - player.xo, stepZ = z - player.zo, step = Math.sqrt(stepX * stepX + stepZ * stepZ);
		float yaw = state.heading * Mth.DEG_TO_RAD;
		boolean board = state.gear == Gear.BOARD;
		// What a board is on the snow with is the less of it the further it is leant over, and is to that side of its rider.
		float leant = board ? state.shown.roll(1) : 0;
		double runs = board ? Mth.lerp(Mth.clamp((Math.abs(leant) - FLAT) / (CARVED - FLAT), 0, 1), BOARD, CUT) : PAIR;
		// In deep snow the skis go through it all, edge or not, and leave a trench as wide as that.
		boolean trench = state.dug > DeepSnow.TRENCHED;
		if (board && runs < BOARD && !trench) {
			double aside = Math.signum(leant) * (BOARD - runs) / 2;
			x -= Mth.cos(yaw) * aside;
			z -= Mth.sin(yaw) * aside;
		}
		// A track goes on from where it was only if the skier has been on the snow since.
		boolean goes = trail.tick == player.tickCount - 1 && step < PUT;
		trail.tick = player.tickCount;
		if (!goes) {
			trail.x = x;
			trail.z = z;
			trail.wide = trail.slid = 0;
			trail.braked = false;
			trail.dug = false;
			return;
		}
		trail.slid += Math.abs(stepX * Mth.cos(yaw) + stepZ * Mth.sin(yaw));
		trail.braked |= state.braking;
		if (trench && step > 1.0E-4) {
			x += stepX / step * AHEAD;
			z += stepZ / step * AHEAD;
		}
		// Where Microvoxel draws the trench down into the snow, it is all there is of the track: on a tick at a time,
		// and nothing laid over the snow, as it would be over the trench.
		// Skis that go sideways through deep snow push all of their length through it, and the trench is as wide as
		// they are long across the way they go: less of that the less sideways they go, and a snowplough's at least.
		if (trench) {
			double sideways = step > 1.0E-4 ? Math.min(1, Math.abs(stepX * Mth.cos(yaw) + stepZ * Mth.sin(yaw)) / step) : 0;
			double wanted = DEEP_WIDER * (board ? Mth.lerp(sideways, BOARD_TRENCH, BOARD_LONG)
					: Math.min(WIDEST, Math.max(Mth.lerp(sideways, TRENCH, SKIS), state.braking ? PLOUGHED : 0)));
			trail.trench = trail.dug ? Mth.lerp(WIDENS, trail.trench, wanted) : wanted;
		}
		if (trench && DeepSnow.trench(level, trail.dug ? trail.dugX : x, trail.dug ? trail.dugZ : z, x, z, y,
				trail.trench, DeepSnow.drawn(state.dug))) {
			trail.dugX = trail.x = x;
			trail.dugZ = trail.z = z;
			trail.dug = true;
			trail.wide = trail.slid = 0;
			trail.braked = false;
			return;
		}
		trail.dug = false;
		double alongX = x - trail.x, alongZ = z - trail.z, length = Math.sqrt(alongX * alongX + alongZ * alongZ);
		if (length < STRETCH) {
			return;
		}

		// Skis that go sideways scrape as much of their length as they go so.
		boolean deep = trench || surface == Surface.POWDER;
		double slips = Math.min(1, trail.slid / length), narrow = board ? BOARD : PAIR;
		// A board has no snowplough: it brakes by going sideways, which is seen in how far it went so.
		double wide = board ? Math.max(Math.min(BOARD_LONG, runs + BOARD_LONG * Math.max(0, slips - CLEAN)), deep ? BOARD_TRENCH : 0)
				: Math.max(slips < CLEAN ? PAIR : Math.min(WIDEST, PAIR + SKIS * slips), Math.max(trail.braked ? PLOUGHED : 0, deep ? TRENCH : 0));
		if (deep) wide *= DEEP_WIDER;
		boolean clean = wide <= narrow && trail.wide <= narrow;
		// It ends across the way that the skier goes now, and begins where the last stretch ended.
		double half = wide / 2, acrossX = step > 1.0E-4 ? -stepZ / step * half : -alongZ / length * half, acrossZ = step > 1.0E-4 ? stepX / step * half : alongX / length * half;
		double leftX = x + acrossX, leftZ = z + acrossZ, rightX = x - acrossX, rightZ = z - acrossZ;
		if (trail.wide <= 0 || !whole(trail.leftX, trail.leftZ, leftX, leftZ, rightX, rightZ, trail.rightX, trail.rightZ)) {
			// There is no such stretch, or it would be folded over: one that is square, then, and not joined.
			acrossX = -alongZ / length * half;
			acrossZ = alongX / length * half;
			leftX = x + acrossX;
			leftZ = z + acrossZ;
			rightX = x - acrossX;
			rightZ = z - acrossZ;
			whole(trail.x + acrossX, trail.z + acrossZ, leftX, leftZ, rightX, rightZ, trail.x - acrossX, trail.z - acrossZ);
		}
		ResourceLocation picture = !clean ? SCRAPED : !board ? RUN : Math.max(wide, trail.wide) * 2 <= BOARD ? BOARD_CUT : BOARD_RUN;
		TextureAtlasSprite sprite = sheet.getSprite(picture);
		// Without its picture there is nothing that would pass for a track.
		if (!sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation())) {
			int life = Math.max(1, (int) (STAYS * share));
			float thick = deep ? THICK_DEEP : THICK;
			laid = 1;
			System.arraycopy(WHOLE, 0, LAID, 0, WHOLE.length);
			lay(level, y, (blockX, blockZ, cell, pieces, corners) -> track(level, sprite, blockX, blockZ, cell, corners, thick, life));
			// Its rims, in the picture of the snow that they were pushed up out of: of a trench, its rounded banks.
			double high = trench ? Mth.clamp(state.dug * BANK, RIM_DEEP, BANK_MOST) : deep ? RIM_DEEP : RIM;
			if (trench && picture != RUN) {
				laid = TrackRims.bands(WHOLE, TrackRims.ONE, BANK_WIDE + high * BANK_SPREAD, high, OVER, FOOT, TrackRims.BANK, LAID, FACES);
			} else {
				laid = TrackRims.bands(WHOLE, picture == RUN ? TrackRims.PAIR : TrackRims.ONE, deep ? RIM_WIDE_DEEP : RIM_WIDE, high, OVER, FOOT, LAID, FACES);
			}
			TextureAtlasSprite snow = minecraft.getBlockRenderer().getBlockModelShaper().getParticleIcon((deep ? Blocks.POWDER_SNOW : Blocks.SNOW_BLOCK).defaultBlockState());
			if (laid > 0) {
				lay(level, y, (blockX, blockZ, cell, pieces, corners) -> rim(level, snow, blockX, blockZ, cell, pieces, corners, high, life));
			}
		}
		trail.x = x;
		trail.z = z;
		trail.leftX = leftX;
		trail.leftZ = leftZ;
		trail.rightX = rightX;
		trail.rightZ = rightZ;
		trail.wide = wide;
		trail.slid = 0;
		trail.braked = false;
	}

	/**
	 * Makes a stretch of its four corners: where it begins on the left, where it ends on the left and on the
	 * right, and where it begins on the right. Its picture runs the way that it goes.
	 *
	 * @return whether that is a stretch that can be drawn: one that bulges nowhere inwards, and is seen from above
	 */
	private static boolean whole(double fromLeftX, double fromLeftZ, double toLeftX, double toLeftZ, double toRightX, double toRightZ, double fromRightX, double fromRightZ) {
		corner(0, fromLeftX, fromLeftZ, 0, 0);
		corner(1, toLeftX, toLeftZ, 0, 1);
		corner(2, toRightX, toRightZ, 1, 1);
		corner(3, fromRightX, fromRightZ, 1, 0);
		return TrackRims.convex(WHOLE, 0);
	}

	private static void corner(int which, double x, double z, double u, double v) {
		WHOLE[which * STRIDE] = x;
		WHOLE[which * STRIDE + 1] = z;
		WHOLE[which * STRIDE + 2] = u;
		WHOLE[which * STRIDE + 3] = v;
		WHOLE[which * STRIDE + 4] = 0;
	}

	/** Makes a piece of what was laid, of so many pieces cut from it and so many corners, all {@link #GATHERED}. */
	@FunctionalInterface
	private interface Pieces {
		void make(int blockX, int blockZ, int cell, int pieces, int corners);
	}

	/**
	 * Puts what was laid on the snow that there is under it near a height: in one piece if that is all of one
	 * height, or in one to a block, or to as much of a block as is of one height; and all of it that is over the
	 * same snow in the one piece.
	 */
	private static void lay(ClientLevel level, double y, Pieces pieces) {
		double leastX = Double.POSITIVE_INFINITY, mostX = Double.NEGATIVE_INFINITY, leastZ = leastX, mostZ = mostX;
		for (int i = 0; i < laid * 4 * STRIDE; i += STRIDE) {
			leastX = Math.min(leastX, LAID[i]);
			mostX = Math.max(mostX, LAID[i]);
			leastZ = Math.min(leastZ, LAID[i + 1]);
			mostZ = Math.max(mostZ, LAID[i + 1]);
		}
		int fromX = Mth.floor(leastX), fromZ = Mth.floor(leastZ), acrossX = Mth.floor(mostX) - fromX + 1, under = acrossX * (Mth.floor(mostZ) - fromZ + 1);
		if (under > UNDER) {
			return;
		}
		for (int i = 0; i < under; i++) {
			int blockX = fromX + i % acrossX, blockZ = fromZ + i / acrossX;
			if (!over(blockX, blockZ)) continue;
			SURFACE.sample(level, blockX, blockZ, y);
			SURFACE.patches((minX, minZ, maxX, maxZ, cell) -> {
				int count = 0, corners = 0;
				for (int which = 0; which < laid; which++) {
					int cut = cut(which, blockX + minX, blockZ + minZ, blockX + maxX, blockZ + maxZ);
					if (cut == 0) continue;
					System.arraycopy(PIECE, 0, GATHERED, corners * STRIDE, cut * STRIDE);
					SIZES[count] = cut;
					WHICH[count++] = which;
					corners += cut;
				}
				if (count > 0) pieces.make(blockX, blockZ, cell, count, corners);
			});
		}
	}

	/** Whether any of what was laid is over a block. */
	private static boolean over(int blockX, int blockZ) {
		for (int which = 0; which < laid; which++) {
			if (cut(which, blockX, blockZ, blockX + 1, blockZ + 1) > 0) return true;
		}
		return false;
	}

	/**
	 * Cuts from one of what was laid what is of it over a block, or over a part of one, into {@link #PIECE}.
	 *
	 * @return how many corners that has, or none if there is next to nothing of it
	 */
	private static int cut(int which, double fromX, double fromZ, double toX, double toZ) {
		int count = cut(LAID, which * 4 * STRIDE, 4, OTHER, 0, fromX, 1);
		count = cut(OTHER, 0, count, PIECE, 0, toX, -1);
		count = cut(PIECE, 0, count, OTHER, 1, fromZ, 1);
		count = cut(OTHER, 0, count, PIECE, 1, toZ, -1);
		double twice = 0;
		for (int i = 0; i < count; i++) {
			int a = i * STRIDE, b = (i + 1) % count * STRIDE;
			twice += PIECE[a] * PIECE[b + 1] - PIECE[b] * PIECE[a + 1];
		}
		return count >= 3 && Math.abs(twice) > SLIVER * 2 ? count : 0;
	}

	/** Keeps of some corners from {@code at} what is on one side of a line along x or along z: over it if {@code side} is 1, under it if it is -1. */
	private static int cut(double[] from, int at, int count, double[] to, int axis, double line, int side) {
		int kept = 0;
		for (int i = 0; i < count; i++) {
			int a = at + i * STRIDE, b = at + (i + 1) % count * STRIDE;
			double in = (from[a + axis] - line) * side, next = (from[b + axis] - line) * side;
			if (in >= 0) {
				System.arraycopy(from, a, to, kept++ * STRIDE, STRIDE);
			}
			if (in >= 0 != next >= 0) {
				// Where the side between the two crosses the line, and what of the picture is there.
				double through = in / (in - next);
				for (int j = 0; j < STRIDE; j++) {
					to[kept * STRIDE + j] = from[a + j] + (from[b + j] - from[a + j]) * through;
				}
				kept++;
			}
		}
		return kept;
	}

	/** Leaves a piece of track that has the corners that were gathered, on the snow that was looked at as {@code which}. */
	private static void track(ClientLevel level, TextureAtlasSprite sprite, int blockX, int blockZ, int which, int count, float thick, int life) {
		// From a place near by, as near as a float tells apart however far out in the world that is.
		float[] corners = new float[count * 4];
		for (int i = 0; i < count; i++) {
			corners[i * 4] = (float) (GATHERED[i * STRIDE] - blockX);
			corners[i * 4 + 1] = (float) (GATHERED[i * STRIDE + 1] - blockZ);
			corners[i * 4 + 2] = sprite.getU((float) GATHERED[i * STRIDE + 2]);
			corners[i * 4 + 3] = sprite.getV((float) GATHERED[i * STRIDE + 3]);
		}
		double y = SURFACE.heights[which] + OVER;
		Minecraft.getInstance().particleEngine.add(new Track(level, blockX, y, blockZ, corners, light(level, blockX, y, blockZ), thick, life, SURFACE.levels[which], SURFACE.states[which], SURFACE.shapes[which]));
	}

	/** Leaves the pieces of rims that were gathered, on the snow that was looked at as {@code which}. */
	private static void rim(ClientLevel level, TextureAtlasSprite snow, int blockX, int blockZ, int which, int pieces, int count, double high, int life) {
		float[] corners = new float[count * 3], faces = new float[pieces * 3];
		for (int i = 0; i < count; i++) {
			corners[i * 3] = (float) (GATHERED[i * STRIDE] - blockX);
			corners[i * 3 + 1] = (float) (GATHERED[i * STRIDE + 1] - blockZ);
			corners[i * 3 + 2] = (float) GATHERED[i * STRIDE + 4];
		}
		for (int i = 0; i < pieces; i++) {
			for (int j = 0; j < 3; j++) faces[i * 3 + j] = (float) FACES[WHICH[i] * 3 + j];
		}
		double y = SURFACE.heights[which];
		Minecraft.getInstance().particleEngine.add(new Rim(level, blockX, y, blockZ, corners, Arrays.copyOf(SIZES, pieces), faces, snow,
				high, light(level, blockX, y + OVER, blockZ), life, SURFACE.levels[which], SURFACE.states[which], SURFACE.shapes[which]));
	}

	private static int light(ClientLevel level, int blockX, double y, int blockZ) {
		return LevelRenderer.getLightColor(level, AT.set(blockX, Mth.floor(y), blockZ));
	}

	/** Where the light is that rims are lit by now. */
	private static float[] light(ClientLevel level, float partialTick) {
		long tick = level.getGameTime();
		if (tick != lightTick || partialTick != lightPartial) {
			lightTick = tick;
			lightPartial = partialTick;
			TrackRims.light(level.getSunAngle(partialTick), level.getRainLevel(partialTick), LIGHT);
		}
		return LIGHT;
	}

	/** A piece of what a track leaves, on the snow. It does not move, and is as light as the snow was when it was left. */
	private abstract static class Piece extends Particle {
		protected final int light;
		private final float fades;
		/** The snow that it lies on, and where that is. */
		private final int onX, onY, onZ;
		private final BlockState on;
		private final VoxelShape onShape;

		Piece(ClientLevel level, double x, double y, double z, float[] corners, int stride, double high, int light, int life, int onY, BlockState on, VoxelShape onShape) {
			super(level, x, y, z);
			this.light = light;
			this.onX = (int) x;
			this.onY = onY;
			this.onZ = (int) z;
			this.on = on;
			this.onShape = onShape;
			lifetime = life;
			fades = Math.min(FADES, life / 2F);
			hasPhysics = false;
			// For whoever asks whether it is in sight.
			float leastX = corners[0], mostX = leastX, leastZ = corners[1], mostZ = leastZ;
			for (int i = stride; i < corners.length; i += stride) {
				leastX = Math.min(leastX, corners[i]);
				mostX = Math.max(mostX, corners[i]);
				leastZ = Math.min(leastZ, corners[i + 1]);
				mostZ = Math.max(mostZ, corners[i + 1]);
			}
			setBoundingBox(new AABB(x + leastX, y, z + leastZ, x + mostX, y + high, z + mostZ));
		}

		@Override
		public void tick() {
			if (age++ >= lifetime) {
				remove();
			} else if ((age & LOOKS) == 0 && (!TrackSurface.unchanged(level, AT.set(onX, onY, onZ), on, onShape)
					|| Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceToSqr(x, y, z) > GONE * GONE)) {
				// Dug up, snowed on or melted; or left so far behind that it would not be seen again before its time was up.
				remove();
			}
		}

		/** How much of it is to be seen, from this far off, as it fades at the last. */
		protected float shown(float offX, float offY, float offZ, float partialTick) {
			float far = offX * offX + offY * offY + offZ * offZ;
			return Math.min(1, (lifetime - age - partialTick) / fades) * Math.min(1, (SEEN * SEEN - far) / (SEEN * SEEN - NEAR * NEAR));
		}
	}

	/** A piece of track, flat on the snow. */
	private static final class Track extends Piece {
		/** Each corner: how far it is from where the piece is, to the east and to the south, and where it is in the sheet of pictures. */
		private final float[] corners;
		private final float thick;

		Track(ClientLevel level, double x, double y, double z, float[] corners, int light, float thick, int life, int onY, BlockState on, VoxelShape onShape) {
			super(level, x, y, z, corners, 4, 0, light, life, onY, on, onShape);
			this.corners = corners;
			this.thick = thick;
		}

		@Override
		public void render(VertexConsumer buffer, Camera camera, float partialTick) {
			Vec3 eye = camera.getPosition();
			float offX = (float) (x - eye.x), offY = (float) (y - eye.y), offZ = (float) (z - eye.z);
			float shown = thick * shown(offX, offY, offZ, partialTick);
			if (shown < SHOWS) {
				return;
			}
			// A fan of four-sided bits about its first corner, the last of which may have only three.
			int last = corners.length - 4;
			for (int i = 4; i < last; i += 8) {
				corner(buffer, 0, offX, offY, offZ, shown);
				corner(buffer, i, offX, offY, offZ, shown);
				corner(buffer, i + 4, offX, offY, offZ, shown);
				corner(buffer, Math.min(i + 8, last), offX, offY, offZ, shown);
			}
		}

		private void corner(VertexConsumer buffer, int which, float offX, float offY, float offZ, float shown) {
			buffer.addVertex(offX + corners[which], offY, offZ + corners[which + 1]).setUv(corners[which + 2], corners[which + 3]).setColor(rCol, gCol, bCol, shown).setLight(light);
		}

		@Override
		public ParticleRenderType getRenderType() {
			return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
		}
	}

	/**
	 * Pieces of the rims of a track that lie over the same snow, standing up from it. They are as solid as the
	 * snow, and so do not fade as a track does but sink back into the snow, as low as it is faded.
	 */
	private static final class Rim extends Piece {
		/** Each corner: how far it is from where the piece is, to the east and to the south, and how far up. */
		private final float[] corners;
		/** How many corners each piece has, one after another, and the way that it faces. */
		private final int[] sizes;
		private final float[] faces;
		private final TextureAtlasSprite snow;

		Rim(ClientLevel level, double x, double y, double z, float[] corners, int[] sizes, float[] faces, TextureAtlasSprite snow, double high, int light, int life, int onY, BlockState on, VoxelShape onShape) {
			super(level, x, y, z, corners, 3, high + OVER, light, life, onY, on, onShape);
			this.corners = corners;
			this.sizes = sizes;
			this.faces = faces;
			this.snow = snow;
		}

		@Override
		public void render(VertexConsumer buffer, Camera camera, float partialTick) {
			Vec3 eye = camera.getPosition();
			float offX = (float) (x - eye.x), offY = (float) (y - eye.y), offZ = (float) (z - eye.z);
			float shown = shown(offX, offY, offZ, partialTick);
			if (shown < SHOWS) {
				return;
			}
			float[] light = light(level, partialTick);
			int first = 0;
			for (int piece = 0; piece < sizes.length; piece++) {
				// The lower it has sunk, the less there is of a side to it.
				float shade = Mth.lerp(shown, 1, TrackRims.shade(faces[piece * 3], faces[piece * 3 + 1], faces[piece * 3 + 2], light));
				int last = first + sizes[piece] - 1;
				for (int i = first + 1; i < last; i += 2) {
					corner(buffer, first, offX, offY, offZ, shown, shade);
					corner(buffer, i, offX, offY, offZ, shown, shade);
					corner(buffer, i + 1, offX, offY, offZ, shown, shade);
					corner(buffer, Math.min(i + 2, last), offX, offY, offZ, shown, shade);
				}
				first += sizes[piece];
			}
		}

		private void corner(VertexConsumer buffer, int which, float offX, float offY, float offZ, float shown, float shade) {
			float east = corners[which * 3], south = corners[which * 3 + 1];
			// The snow's picture lies on it as it does on the top of the block under it.
			buffer.addVertex(offX + east, offY + corners[which * 3 + 2] * shown, offZ + south).setUv(snow.getU(east), snow.getV(south))
					.setColor(rCol * shade, gCol * shade, bCol * shade, 1).setLight(light);
		}

		@Override
		public ParticleRenderType getRenderType() {
			return ParticleRenderType.TERRAIN_SHEET;
		}
	}
}
