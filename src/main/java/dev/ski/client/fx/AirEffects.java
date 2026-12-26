package dev.ski.client.fx;

import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.VertexConsumer;

import dev.ski.Ski;
import dev.ski.client.config.ClientConfig;
import dev.ski.client.sound.WindSound;
import dev.ski.core.terrain.Surface;
import dev.ski.rider.RiderState;
import dev.ski.terrain.Terrain;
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
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The air that a skier goes through, as the one skiing has it: what is in it, and what is gone by close.
 *
 * <p>Cold air on a mountain has snow in it, too fine to be seen falling but seen well enough going by: the
 * faster the skier goes, the more of it there is, drawn out into streaks by how fast it goes past the eyes.
 * It hangs where it is, and so in a long fall it is seen to go up past them. Then whatever stands beside the
 * way they go, a tree or a rock or a wall, is heard to go by them with a rush, from its own side and from where
 * it is, and the wind in their ears has a gust of it.
 *
 * <p>All of this is for the eyes and the ears of the player of this client, who goes through the air: nobody
 * else is told of it.
 */
public final class AirEffects {
	private static final ResourceLocation[] MOTES = {Ski.id("snow_0"), Ski.id("snow_1"), Ski.id("snow_2"), Ski.id("snow_3")};
	private static final ResourceLocation MOTE_ELSE = ResourceLocation.withDefaultNamespace("generic_0");
	private static final SoundEvent PASS = SoundEvent.createVariableRangeEvent(Ski.id("pass"));

	/** The speed through the air from which motes are seen, and the one from which there are as many as there get to be in a tick. */
	private static final double MOTES_FROM = 0.35, MOTES_FULL = 1.6, MOTES_MOST = 6;
	/** A mote is put where the skier will be this many ticks from now, give or take, and no nearer to where their eyes go by than this, nor further. */
	private static final double COMING_LEAST = 2, COMING_MOST = 9, ASIDE_LEAST = 0.6, ASIDE_MOST = 3.5;
	/** How long it is there after the eyes have gone past it, in ticks, give or take as much again. */
	private static final int AFTER = 8;
	/** How fast a mote drifts, and sinks, in blocks a tick. */
	private static final double DRIFT = 0.01, SINKS = 0.006;
	/** Half the width of a mote, in blocks; how long it is drawn, as so many ticks of how fast it goes by the eyes; and no longer than this, in blocks. */
	private static final float MOTE_SIZE = 0.011F, STREAK = 0.7F, STREAK_MOST = 2.2F;
	/** How clear a mote is when it is near, and from how far off it fades, to nothing as far off as they are made. */
	private static final float CLEAR = 0.55F, FADES_FROM = 8;

	/**
	 * Something is heard going by that is no further to the side than this, and at least this far out of the
	 * slope of the ground, so that the slope itself is not heard; from this speed, along the ground, and as loud
	 * as it gets at this one. The sides are looked at from the knees and the head, every so far along the way
	 * gone in a tick, so as not to miss a trunk between one tick and the next.
	 */
	private static final double PASS_REACH = 2.6, PASS_OUT = 1, PASS_FROM = 0.55, PASS_FULL = 1.6, PASS_STEP = 0.5;
	private static final double[] PASS_HEIGHTS = {0.8, 1.6};
	/** One side does not rush again for this many ticks after it did. */
	private static final int PASS_AGAIN = 4;

	/** Whether there was something close by on the right and on the left in the last tick, and how long until each may rush again. */
	private static final boolean[] near = new boolean[2];
	private static final int[] quiet = new int[2];
	/** Whether the last ground that the skier was on was snow, which there is snow in the air over, however warm. */
	private static boolean snowy;

	private AirEffects() {
	}

	/** Clears per-session state when disconnecting from a world. */
	public static void reset() {
		near[0] = near[1] = false;
		quiet[0] = quiet[1] = 0;
		snowy = false;
	}

	/** Called at the end of each tick of the player of this client, who is skiing. */
	public static void tick(Player player, RiderState state) {
		if (!(player.level() instanceof ClientLevel level)) {
			return;
		}
		if (!state.airborne) {
			Surface surface = Terrain.surface(player);
			snowy = surface == Surface.SNOW || surface == Surface.POWDER;
		}
		Vec3 going = player.getDeltaMovement();
		motes(player, level, going);
		passing(player, state, level, going);
	}

	private static void motes(Player player, ClientLevel level, Vec3 going) {
		Minecraft minecraft = Minecraft.getInstance();
		double speed = going.length();
		BlockPos eyes = BlockPos.containing(player.getEyePosition());
		if (speed < MOTES_FROM || ClientConfig.snow <= 0 || !snowy && !level.getBiome(eyes).value().coldEnoughToSnow(eyes)
				|| !(minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_PARTICLES) instanceof TextureAtlas sheet)) {
			return;
		}
		RandomSource random = player.getRandom();
		double many = SnowSpray.share() * Mth.clamp((speed - MOTES_FROM) / (MOTES_FULL - MOTES_FROM), 0, 1) * MOTES_MOST;
		int count = Mth.floor(many + random.nextDouble());
		if (count <= 0) {
			return;
		}
		// Two ways across the way gone, to put them round it by.
		Vec3 ahead = going.scale(1 / speed);
		Vec3 across = ahead.cross(new Vec3(0, 1, 0));
		across = across.lengthSqr() < 1.0E-4 ? new Vec3(1, 0, 0) : across.normalize();
		Vec3 over = across.cross(ahead);
		Vec3 eye = player.getEyePosition();
		int light = LevelRenderer.getLightColor(level, eyes);
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		for (int i = 0; i < count; i++) {
			double coming = Mth.lerp(random.nextDouble(), COMING_LEAST, COMING_MOST);
			// As many as far out as near in: there is more of the air further out.
			double aside = Mth.lerp(Math.sqrt(random.nextDouble()), ASIDE_LEAST, ASIDE_MOST), round = random.nextDouble() * Mth.TWO_PI;
			Vec3 put = eye.add(going.scale(coming)).add(across.scale(Math.cos(round) * aside)).add(over.scale(Math.sin(round) * aside));
			if (!level.getBlockState(at.set(put.x, put.y, put.z)).isAir()) {
				continue;
			}
			TextureAtlasSprite sprite = sheet.getSprite(MOTES[random.nextInt(MOTES.length)]);
			if (sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation())) {
				sprite = sheet.getSprite(MOTE_ELSE);
			}
			minecraft.particleEngine.add(new Mote(level, put.x, put.y, put.z, sprite, light, (int) coming + AFTER + random.nextInt(AFTER)));
		}
	}

	/** Listens to either side for what goes by close: see {@link #PASS_REACH}. */
	private static void passing(Player player, RiderState state, ClientLevel level, Vec3 going) {
		double speed = Math.sqrt(going.x * going.x + going.z * going.z);
		for (int side = 0; side < 2; side++) {
			quiet[side] = Math.max(0, quiet[side] - 1);
		}
		if (speed < PASS_FROM) {
			near[0] = near[1] = false;
			return;
		}
		double headX = going.x / speed, headZ = going.z / speed, rightX = -headZ, rightZ = headX;
		Vec3 from = new Vec3(player.xo, player.yo, player.zo), to = player.position();
		int steps = Math.max(1, Mth.ceil(from.distanceTo(to) / PASS_STEP));
		float loud = (float) Mth.clamp((speed - PASS_FROM) / (PASS_FULL - PASS_FROM), 0, 1);
		for (int side = 0; side < 2; side++) {
			double out = side == 0 ? 1 : -1;
			BlockHitResult closest = null;
			double nearest = PASS_REACH;
			for (int step = 1; step <= steps; step++) {
				Vec3 by = from.lerp(to, step / (double) steps);
				for (double high : PASS_HEIGHTS) {
					Vec3 start = by.add(0, high, 0), end = start.add(rightX * out * PASS_REACH, 0, rightZ * out * PASS_REACH);
					BlockHitResult hit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
					if (hit.getType() != HitResult.Type.BLOCK) {
						continue;
					}
					double far = Math.sqrt((hit.getLocation().x - start.x) * (hit.getLocation().x - start.x) + (hit.getLocation().z - start.z) * (hit.getLocation().z - start.z));
					// The slope that the skier is on comes up beside them, going across it: that is not something that goes by.
					double ground = by.y + state.rise(hit.getLocation().x - by.x, hit.getLocation().z - by.z);
					if (far < nearest && hit.getLocation().y - ground > PASS_OUT) {
						nearest = far;
						closest = hit;
					}
				}
			}
			boolean close = closest != null;
			if (close && !near[side] && quiet[side] == 0) {
				float closeness = (float) (1 - nearest / PASS_REACH);
				Vec3 where = closest.getLocation();
				RandomSource random = player.getRandom();
				level.playLocalSound(where.x, where.y, where.z, PASS, SoundSource.PLAYERS, (0.3F + 0.7F * closeness) * (0.35F + 0.65F * loud),
						0.85F + loud * 0.3F + random.nextFloat() * 0.1F, false);
				WindSound.gust(closeness * (0.4F + 0.6F * loud));
				quiet[side] = PASS_AGAIN;
			}
			near[side] = close;
		}
	}

	/**
	 * A mote of snow in the air. It hangs where it is, all but, and is drawn as a streak the way it goes past
	 * the eyes: from where it is now back to where it was, as seen from them, a little while before.
	 */
	private static final class Mote extends Particle {
		private final TextureAtlasSprite sprite;
		private final int light;

		Mote(ClientLevel level, double x, double y, double z, TextureAtlasSprite sprite, int light, int life) {
			super(level, x, y, z);
			this.sprite = sprite;
			this.light = light;
			xd = (random.nextDouble() - 0.5) * 2 * DRIFT;
			yd = -SINKS * (0.5 + random.nextDouble());
			zd = (random.nextDouble() - 0.5) * 2 * DRIFT;
			lifetime = life;
			hasPhysics = false;
			setSize(0.1F, 0.1F);
		}

		@Override
		public void tick() {
			xo = x;
			yo = y;
			zo = z;
			if (age++ >= lifetime) {
				remove();
				return;
			}
			setPos(x + xd, y + yd, z + zd);
		}

		@Override
		public void render(VertexConsumer buffer, Camera camera, float partialTick) {
			Player seer = Minecraft.getInstance().player;
			Vec3 eye = camera.getPosition(), by = seer == null ? Vec3.ZERO : seer.getDeltaMovement();
			Vector3f at = new Vector3f((float) (Mth.lerp(partialTick, xo, x) - eye.x), (float) (Mth.lerp(partialTick, yo, y) - eye.y), (float) (Mth.lerp(partialTick, zo, z) - eye.z));
			float far = at.length();
			float shown = CLEAR * Math.min(1, (age + partialTick) / 3) * Mth.clamp((lifetime - age - partialTick) / 3, 0, 1)
					* Mth.clamp(1 - (far - FADES_FROM) / (float) (COMING_MOST * 2), 0, 1);
			if (shown < 0.02F || far < 0.2F) {
				return;
			}
			// How it goes past the eyes: back from where it is to where it was a little while before.
			Vector3f past = new Vector3f((float) (xd - by.x), (float) (yd - by.y), (float) (zd - by.z)).mul(STREAK);
			if (past.length() > STREAK_MOST) {
				past.normalize(STREAK_MOST);
			}
			Vector3f half = past.mul(-0.5F), middle = new Vector3f(at).add(half);
			// Across the streak and across the line of sight, so that it is seen flat on.
			Vector3f wide = new Vector3f(half).cross(middle);
			if (wide.lengthSquared() < 1.0E-8F) {
				wide.set(camera.getLeftVector());
			}
			wide.normalize(MOTE_SIZE);
			if (half.length() < MOTE_SIZE) {
				half.set(camera.getUpVector()).mul(MOTE_SIZE);
			}
			float u0 = sprite.getU0(), u1 = sprite.getU1(), v0 = sprite.getV0(), v1 = sprite.getV1();
			// Round the way that has it seen from the eyes.
			vertex(buffer, middle, half, wide, -1, -1, u0, v0, shown);
			vertex(buffer, middle, half, wide, 1, -1, u0, v1, shown);
			vertex(buffer, middle, half, wide, 1, 1, u1, v1, shown);
			vertex(buffer, middle, half, wide, -1, 1, u1, v0, shown);
		}

		private void vertex(VertexConsumer buffer, Vector3f middle, Vector3f along, Vector3f wide, float a, float w, float u, float v, float shown) {
			buffer.addVertex(middle.x + along.x * a + wide.x * w, middle.y + along.y * a + wide.y * w, middle.z + along.z * a + wide.z * w)
					.setUv(u, v).setColor(0.95F, 0.97F, 1, shown).setLight(light);
		}

		@Override
		public ParticleRenderType getRenderType() {
			return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
		}
	}
}
