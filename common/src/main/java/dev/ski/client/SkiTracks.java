package dev.ski.client;

import java.util.Map;
import java.util.WeakHashMap;

import com.mojang.blaze3d.vertex.VertexConsumer;

import dev.ski.Ski;
import dev.ski.SkiGear;
import dev.ski.SkiState;
import dev.ski.SkiTerrain;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The tracks that skis leave in snow: two lines where they ran straight, and all of the width that they
 * scraped where they were slid on sideways, or braked with, or ran deep. A board leaves the one band that it
 * is wide, the line that its edge cuts where it was leant over on that, and all of its length where it was put
 * across.
 *
 * <p>A track is laid a stretch at a time behind the skier, each stretch joined to the last, and lies flat on
 * the snow that is seen there. Where that is not all of a height, the stretch is cut along the sides of the
 * blocks under it, and each piece of it lies on its own; and where a block is not all of a height, as one of
 * the octant mod's may be in each of its sixteen quarter-block columns, along the sides of those. A piece does nothing from
 * then on but grow old: it is a picture drawn once to the tick it was laid in. It is gone when its time is up,
 * when the snow under it is no longer what it was, or when it is too far off to be seen; and like the snow
 * that is thrown, it is this client's own, and there is less of it the less the player wants of particles.
 */
final class SkiTracks {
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
	/**
	 * The stretch that is being laid, and a piece cut from it, with what a cut is made from: corner after
	 * corner, each where it is in the world and then where it is in the picture.
	 */
	private static final double[] WHOLE = new double[4 * 4], PIECE = new double[4 * 12], OTHER = new double[4 * 12];
	private static final SkiTrackSurface SURFACE = new SkiTrackSurface();

	private SkiTracks() {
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
	}

	/** Lays what there is to lay of the track of a skier who slides on snow, from where they are on top of it. */
	static void on(Player player, SkiState state, SkiTerrain.Surface surface, double x, double y, double z) {
		Minecraft minecraft = Minecraft.getInstance();
		double share = SkiSnow.share();
		if (share <= 0 || surface == SkiTerrain.Surface.ICE || !(player.level() instanceof ClientLevel level)
				|| !(minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_PARTICLES) instanceof TextureAtlas sheet)
				|| minecraft.gameRenderer.getMainCamera().getPosition().distanceToSqr(x, y, z) > SEEN * SEEN) {
			return;
		}
		Trail trail = TRAILS.computeIfAbsent(player, whose -> new Trail());
		double stepX = x - player.xo, stepZ = z - player.zo, step = Math.sqrt(stepX * stepX + stepZ * stepZ);
		float yaw = state.heading * Mth.DEG_TO_RAD;
		boolean board = state.gear == SkiGear.BOARD;
		// What a board is on the snow with is the less of it the further it is leant over, and is to that side of its rider.
		float leant = board ? state.roll(1) : 0;
		double runs = board ? Mth.lerp(Mth.clamp((Math.abs(leant) - FLAT) / (CARVED - FLAT), 0, 1), BOARD, CUT) : PAIR;
		if (board && runs < BOARD) {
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
			return;
		}
		trail.slid += Math.abs(stepX * Mth.cos(yaw) + stepZ * Mth.sin(yaw));
		trail.braked |= state.braking;
		double alongX = x - trail.x, alongZ = z - trail.z, length = Math.sqrt(alongX * alongX + alongZ * alongZ);
		if (length < STRETCH) {
			return;
		}

		// Skis that go sideways scrape as much of their length as they go so.
		boolean deep = surface == SkiTerrain.Surface.POWDER;
		double slips = Math.min(1, trail.slid / length), narrow = board ? BOARD : PAIR;
		// A board has no snowplough: it brakes by going sideways, which is seen in how far it went so.
		double wide = board ? Math.max(Math.min(BOARD_LONG, runs + BOARD_LONG * Math.max(0, slips - CLEAN)), deep ? BOARD_TRENCH : 0)
				: Math.max(slips < CLEAN ? PAIR : Math.min(WIDEST, PAIR + SKIS * slips), Math.max(trail.braked ? PLOUGHED : 0, deep ? TRENCH : 0));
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
		TextureAtlasSprite sprite = sheet.getSprite(!clean ? SCRAPED : !board ? RUN : Math.max(wide, trail.wide) * 2 <= BOARD ? BOARD_CUT : BOARD_RUN);
		// Without its picture there is nothing that would pass for a track.
		if (!sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation())) {
			lay(level, sprite, y, deep ? THICK_DEEP : THICK, Math.max(1, (int) (STAYS * share)));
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
		for (int i = 0; i < 4; i++) {
			int a = i * 4, b = (i + 1) % 4 * 4, c = (i + 2) % 4 * 4;
			if ((WHOLE[b] - WHOLE[a]) * (WHOLE[c + 1] - WHOLE[b + 1]) - (WHOLE[b + 1] - WHOLE[a + 1]) * (WHOLE[c] - WHOLE[b]) > -1.0E-6) {
				return false;
			}
		}
		return true;
	}

	private static void corner(int which, double x, double z, double u, double v) {
		WHOLE[which * 4] = x;
		WHOLE[which * 4 + 1] = z;
		WHOLE[which * 4 + 2] = u;
		WHOLE[which * 4 + 3] = v;
	}

	/**
	 * Puts the stretch that was made on the snow that there is under it near a height: in one piece if that is
	 * all of one height, or in one to a block, or to as much of a block as is of one height.
	 */
	private static void lay(ClientLevel level, TextureAtlasSprite sprite, double y, float thick, int life) {
		double leastX = WHOLE[0], mostX = leastX, leastZ = WHOLE[1], mostZ = leastZ;
		for (int i = 4; i < 16; i += 4) {
			leastX = Math.min(leastX, WHOLE[i]);
			mostX = Math.max(mostX, WHOLE[i]);
			leastZ = Math.min(leastZ, WHOLE[i + 1]);
			mostZ = Math.max(mostZ, WHOLE[i + 1]);
		}
		int fromX = Mth.floor(leastX), fromZ = Mth.floor(leastZ), acrossX = Mth.floor(mostX) - fromX + 1, under = acrossX * (Mth.floor(mostZ) - fromZ + 1);
		if (under > UNDER) {
			return;
		}
		for (int i = 0; i < under; i++) {
			int blockX = fromX + i % acrossX, blockZ = fromZ + i / acrossX;
			if (cut(blockX, blockZ, blockX + 1, blockZ + 1) == 0) continue;
			SURFACE.sample(level, blockX, blockZ, y);
			SURFACE.patches((minX, minZ, maxX, maxZ, cell) -> {
				int count = cut(blockX + minX, blockZ + minZ, blockX + maxX, blockZ + maxZ);
				if (count > 0) piece(level, sprite, PIECE, count, blockX, blockZ, cell, thick, life);
			});
		}
	}

	/**
	 * Cuts from the stretch what is of it over a block, or over a part of one, into {@link #PIECE}.
	 *
	 * @return how many corners that has, or none if there is next to nothing of it
	 */
	private static int cut(double fromX, double fromZ, double toX, double toZ) {
		int count = cut(WHOLE, 4, OTHER, 0, fromX, 1);
		count = cut(OTHER, count, PIECE, 0, toX, -1);
		count = cut(PIECE, count, OTHER, 1, fromZ, 1);
		count = cut(OTHER, count, PIECE, 1, toZ, -1);
		double twice = 0;
		for (int i = 0; i < count; i++) {
			int a = i * 4, b = (i + 1) % count * 4;
			twice += PIECE[a] * PIECE[b + 1] - PIECE[b] * PIECE[a + 1];
		}
		return count >= 3 && Math.abs(twice) > SLIVER * 2 ? count : 0;
	}

	/** Keeps of some corners what is on one side of a line along x or along z: over it if {@code side} is 1, under it if it is -1. */
	private static int cut(double[] from, int count, double[] to, int axis, double line, int side) {
		int kept = 0;
		for (int i = 0; i < count; i++) {
			int a = i * 4, b = (i + 1) % count * 4;
			double in = (from[a + axis] - line) * side, next = (from[b + axis] - line) * side;
			if (in >= 0) {
				System.arraycopy(from, a, to, kept++ * 4, 4);
			}
			if (in >= 0 != next >= 0) {
				// Where the side between the two crosses the line, and what of the picture is there.
				double through = in / (in - next);
				for (int j = 0; j < 4; j++) {
					to[kept * 4 + j] = from[a + j] + (from[b + j] - from[a + j]) * through;
				}
				kept++;
			}
		}
		return kept;
	}

	/** Leaves a piece of track that has these corners, on the snow that was looked at as {@code which}. */
	private static void piece(ClientLevel level, TextureAtlasSprite sprite, double[] from, int count, int blockX, int blockZ, int which, float thick, int life) {
		// From a place near by, as near as a float tells apart however far out in the world that is.
		float[] corners = new float[count * 4];
		for (int i = 0; i < count * 4; i += 4) {
			corners[i] = (float) (from[i] - blockX);
			corners[i + 1] = (float) (from[i + 1] - blockZ);
			corners[i + 2] = sprite.getU((float) from[i + 2]);
			corners[i + 3] = sprite.getV((float) from[i + 3]);
		}
		double y = SURFACE.heights[which] + OVER;
		int light = LevelRenderer.getLightColor(level, AT.set(blockX, Mth.floor(y), blockZ));
		Minecraft.getInstance().particleEngine.add(new Track(level, blockX, y, blockZ, corners, light, thick, life, SURFACE.levels[which], SURFACE.states[which], SURFACE.shapes[which]));
	}

	/** A piece of track, flat on the snow. It does not move, and is as light as the snow was when it was left. */
	private static final class Track extends Particle {
		/** Each corner: how far it is from where the piece is, to the east and to the south, and where it is in the sheet of pictures. */
		private final float[] corners;
		private final int light;
		private final float thick, fades;
		/** The snow that it lies on, and where that is. */
		private final int onX, onY, onZ;
		private final BlockState on;
		private final VoxelShape onShape;

		Track(ClientLevel level, double x, double y, double z, float[] corners, int light, float thick, int life, int onY, BlockState on, VoxelShape onShape) {
			super(level, x, y, z);
			this.corners = corners;
			this.light = light;
			this.thick = thick;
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
			for (int i = 4; i < corners.length; i += 4) {
				leastX = Math.min(leastX, corners[i]);
				mostX = Math.max(mostX, corners[i]);
				leastZ = Math.min(leastZ, corners[i + 1]);
				mostZ = Math.max(mostZ, corners[i + 1]);
			}
			setBoundingBox(new AABB(x + leastX, y, z + leastZ, x + mostX, y, z + mostZ));
		}

		@Override
		public void tick() {
			if (age++ >= lifetime) {
				remove();
			} else if ((age & LOOKS) == 0 && (!SkiTrackSurface.unchanged(level, AT.set(onX, onY, onZ), on, onShape)
					|| Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceToSqr(x, y, z) > GONE * GONE)) {
				// Dug up, snowed on or melted; or left so far behind that it would not be seen again before its time was up.
				remove();
			}
		}

		@Override
		public void render(VertexConsumer buffer, Camera camera, float partialTick) {
			Vec3 eye = camera.getPosition();
			float offX = (float) (x - eye.x), offY = (float) (y - eye.y), offZ = (float) (z - eye.z);
			float far = offX * offX + offY * offY + offZ * offZ;
			float shown = thick * Math.min(1, (lifetime - age - partialTick) / fades) * Math.min(1, (SEEN * SEEN - far) / (SEEN * SEEN - NEAR * NEAR));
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
}
