package dev.ski.client.fx;

import dev.ski.core.terrain.Surface;
import org.jetbrains.annotations.Nullable;

import com.mojang.blaze3d.vertex.VertexConsumer;

import dev.ski.Ski;
import dev.ski.client.config.ClientConfig;
import dev.ski.rider.RiderState;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * What skis throw up from water and from lava that they ride on. The tips part it, and it goes up and out to
 * either side of them; behind the tails it stands up in a plume, the higher the faster; and skis that are
 * turned or slid on throw a sheet of it off to the outside. What comes down again is foam, which is left
 * behind on the top of it and spreads out to either side into a wake, and the finest of it hangs as mist. Of
 * lava it is all alight: it cools as it flies, sparks go up from it, what it leaves on the lava is a scar that
 * glows and goes dark, and what hangs over it is smoke.
 *
 * <p>All of it is this client's own, as the snow of {@link SnowSpray} is, and there is as much of it as there is
 * of that: less the less the player wants of particles, and the further off it is thrown. None of it looks at
 * the blocks about it. What flies is gone when it is back down to as high as it was thrown from, and what
 * lies there lies as high as that.
 */
public final class FluidSpray {
	private static final ResourceLocation[] DROPS = named("spray_", 4), FOAM = named("foam_", 3), RIPPLE = named("ripple", 1), MIST = named("snow_dust_", 4);
	/** What the game has of its own to draw them with, should ours not be there. */
	private static final ResourceLocation DROP_ELSE = ResourceLocation.withDefaultNamespace("generic_1"), MIST_ELSE = ResourceLocation.withDefaultNamespace("generic_7");

	/**
	 * Up to this far from the eye all of it is there. From there on it thins out, to none where it is too
	 * small to be made out: which for the drops is nearer by than for the foam and the mist.
	 */
	private static final double NEAR = 16, DROPS_SEEN = 56, FOAM_SEEN = 96;
	/**
	 * The most drops in a tick that are parted by the tips, that go up behind the tails, and that are thrown
	 * off to the side; the most sparks, which only lava has; and the most pieces of foam and puffs of mist,
	 * which are few and big, and stay.
	 */
	private static final double BOW_MOST = 6, TAIL_MOST = 5, SIDE_MOST = 8, SPARKS_MOST = 2.5, FOAM_MOST = 1.6, MIST_MOST = 0.5;
	/** It is not thrown to the side faster than this, however fast the skis slide. */
	private static final double THROWN_MOST = 0.5;
	/** Skis that go sideways by less than this in a tick are not seen to: which way a turn throws it is then told by the turn. */
	private static final double SLIPS = 0.005;
	/** Any faster than this throws up no more than this does, and any slower than {@link #SLOW} only leaves foam. */
	private static final double FAST = 1.2, SLOW = 0.2;
	/** How much of the colour of the water it has, which is not the same in a swamp as in a warm sea. The rest of it is white. */
	private static final float TINTED = 0.3F;

	/** How fast a drop falls, in blocks per tick per tick, and a spark; and how much of its speed the air leaves each of them in a tick. */
	private static final float FALLS = 0.04F, SPARK_FALLS = 0.004F, KEPT = 0.98F, SPARK_KEPT = 0.9F;
	/** How long a drop is there at the most, in ticks, and for how many of them at the last it dwindles. */
	private static final int DROP_LIFE = 40, DWINDLES = 4;
	/** Half the width of a drop's picture, in blocks. */
	private static final float DROP_SIZE = 0.07F;
	/** How far over the water the foam lies at the least, and how much further it may, in blocks: no two pieces of it at one height, which would be drawn through one another. */
	private static final double OVER = 0.012, OVER_MORE = 0.03;
	/** How much of its speed the water leaves a piece of foam each tick, how much wider it gets than it was, and for how many ticks it comes to be seen. */
	private static final float FOAM_KEPT = 0.92F, FOAM_GROWS = 1.6F, RING_GROWS = 2.5F, COMES = 2;
	/** How long a piece of foam lies at the least, in ticks, and how much longer it may; and a scar on lava, which is soon closed. */
	private static final int FOAM_LIFE = 24, FOAM_LONGER = 14, SCAR_LIFE = 14, SCAR_LONGER = 8;
	/** How much of its speed the air leaves a puff each tick, and how much wider it gets than it was. */
	private static final float MIST_KEPT = 0.9F, MIST_GROWS = 1.5F;
	/** How long a puff hangs at the least, in ticks, and how much longer it may. */
	private static final int MIST_LIFE = 22, MIST_LONGER = 14;
	/** How much faster smoke sets off upward than mist does, in blocks per tick. */
	private static final double SMOKE_RISES = 0.03;

	/** Per-call rendering context passed explicitly so no ClientLevel or TextureAtlas is ever pinned statically. */
	private record Context(ClientLevel level, TextureAtlas sheet, RandomSource random, double drops, double foam,
			int light, int air, boolean hot, float red, float green, float blue) {
		int count(double many) {
			return Mth.floor(many + random.nextDouble());
		}

		double jitter() {
			return (random.nextDouble() - 0.5) * 0.04;
		}

		TextureAtlasSprite sprite(ResourceLocation[] names, ResourceLocation otherwise) {
			TextureAtlasSprite sprite = sheet.getSprite(names[random.nextInt(names.length)]);
			return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation()) ? sheet.getSprite(otherwise) : sprite;
		}

		void drop(double x, double y, double z, double xd, double yd, double zd, double floor) {
			// Some of the water is white with air, and some of it is not.
			float white = hot ? 1 : random.nextFloat();
			Minecraft.getInstance().particleEngine.add(new Drop(level, x, y, z, xd, yd, zd, sprite(DROPS, DROP_ELSE), light, floor, hot, false,
					Mth.lerp(white, red, 1), Mth.lerp(white, green, 1), Mth.lerp(white, blue, 1)));
		}

		void spark(double x, double y, double z, double xd, double yd, double zd, double floor) {
			Minecraft.getInstance().particleEngine.add(new Drop(level, x, y, z, xd, yd, zd, sprite(DROPS, DROP_ELSE), light, floor, true, true, 1, 1, 1));
		}

		void foam(ResourceLocation[] names, double x, double y, double z, double xd, double zd, float size, float grows, float thick, int life) {
			Minecraft.getInstance().particleEngine.add(new Foam(level, x, y + OVER + random.nextDouble() * OVER_MORE, z, xd, zd, sprite(names, MIST_ELSE), light, size, grows, thick,
					hot ? SCAR_LIFE + random.nextInt(SCAR_LONGER) : life, hot, Mth.lerp(0.5F, red, 1), Mth.lerp(0.5F, green, 1), Mth.lerp(0.5F, blue, 1)));
		}

		/** A puff of mist, or over lava one of smoke, which is dark and thick, and goes up. */
		void mist(double x, double y, double z, double xd, double yd, double zd, float size, float thick, int life) {
			float shade = hot ? 0.12F + random.nextFloat() * 0.1F : 1;
			Minecraft.getInstance().particleEngine.add(new Mist(level, x, y, z, xd, hot ? yd + SMOKE_RISES : yd, zd, sprite(MIST, MIST_ELSE), air, size,
					hot ? thick * 1.6F : thick, hot ? life + MIST_LONGER : life,
					hot ? shade : Mth.lerp(0.5F, red, 1), hot ? shade : Mth.lerp(0.5F, green, 1), hot ? shade : Mth.lerp(0.5F, blue, 1)));
		}
	}

	private FluidSpray() {
	}

	private static ResourceLocation[] named(String name, int count) {
		ResourceLocation[] names = new ResourceLocation[count];
		for (int i = 0; i < count; i++) {
			names[i] = Ski.id(count == 1 ? name : name + i);
		}
		return names;
	}

	/**
	 * Looks at how much a skier is to be seen to throw up, which is nothing if they are too far off, and at
	 * what it is that they throw: how light it is where they are, and what colour the water has there. Lava is
	 * its own light and has its own colours.
	 */
	@Nullable
	private static Context ready(Player player, Surface surface, double x, double y, double z) {
		Minecraft minecraft = Minecraft.getInstance();
		if (ClientConfig.snow <= 0 || !(player.level() instanceof ClientLevel around)
				|| !(minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_PARTICLES) instanceof TextureAtlas atlas)) {
			return null;
		}
		double share = SnowSpray.share();
		double far = Math.sqrt(minecraft.gameRenderer.getMainCamera().getPosition().distanceToSqr(x, y, z));
		double drops = share * Mth.clamp((DROPS_SEEN - far) / (DROPS_SEEN - NEAR), 0, 1);
		double foam = share * Mth.clamp((FOAM_SEEN - far) / (FOAM_SEEN - NEAR), 0, 1);
		if (foam <= 0) {
			return null;
		}
		boolean hot = surface == Surface.LAVA;
		// Where the skier's middle is, and not their feet.
		int air = LevelRenderer.getLightColor(around, player.blockPosition().above());
		int light;
		float red, green, blue;
		if (hot) {
			light = LightTexture.FULL_BRIGHT;
			red = green = blue = 1;
		} else {
			light = air;
			int water = BiomeColors.getAverageWaterColor(around, player.blockPosition());
			red = Mth.lerp(TINTED, 1, (water >> 16 & 255) / 255F);
			green = Mth.lerp(TINTED, 1, (water >> 8 & 255) / 255F);
			blue = Mth.lerp(TINTED, 1, (water & 255) / 255F);
		}
		return new Context(around, atlas, player.getRandom(), drops, foam, light, air, hot, red, green, blue);
	}

	/**
	 * What a skier throws up in a tick on water or lava, from where they are on top of it.
	 *
	 * <p>Of the player of this client it is known how fast the skis slip and whether they brake. Of anyone else
	 * there is only how they are seen to move, and what they throw is made out from that as well as it can be.
	 */
	public static void thrown(Player player, RiderState state, Surface surface, double x, double y, double z) {
		Context ctx = ready(player, surface, x, y, z);
		if (ctx == null) {
			return;
		}
		RandomSource random = ctx.random();
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw), rightX = -headZ, rightZ = headX;
		double speed = Math.min(FAST, state.speed), fast = Math.max(0, speed - SLOW);
		// It is thrown the way the skis go sideways, which at the least is to the outside of a turn.
		double across = (player.getX() - player.xo) * rightX + (player.getZ() - player.zo) * rightZ;
		double slip = Math.min(FAST, Math.max(state.skid, Math.abs(across)));
		double out = player.isLocalPlayer() && Math.abs(across) > SLIPS ? Math.signum(across) : -Math.signum(state.turn);
		double carve = out == 0 ? 0 : slip * 8 + Math.abs(state.turn) / 14 * speed * 2;
		// Skis that brake are set across the way they go, and push more of it ahead of them.
		double pushed = state.braking ? 1.5 : 1;

		// Off the tips, which part it: up and out to either side, and on with the skier, who leaves it behind all the same.
		for (int i = ctx.count(Math.min(BOW_MOST, fast * 9 * pushed) * ctx.drops()); i > 0; i--) {
			double side = random.nextBoolean() ? 1 : -1;
			double along = random.nextDouble() * 1.1 - 0.3, off = side * (0.18 + random.nextDouble() * 0.12);
			double far = side * (0.04 + speed * (0.08 + random.nextDouble() * 0.16)), on = speed * (0.35 + random.nextDouble() * 0.35) * pushed;
			ctx.drop(x + headX * along + rightX * off, y + 0.03 + random.nextDouble() * 0.06, z + headZ * along + rightZ * off,
					rightX * far + headX * on + ctx.jitter(), 0.05 + speed * (0.06 + random.nextDouble() * 0.14), rightZ * far + headZ * on + ctx.jitter(), y);
		}
		// Behind the tails, where it closes again and stands up: the faster the higher.
		for (int i = ctx.count(Math.min(TAIL_MOST, fast * 8) * ctx.drops()); i > 0; i--) {
			double along = -0.6 - random.nextDouble() * 0.4, off = (random.nextDouble() - 0.5) * 0.36;
			double far = (random.nextDouble() - 0.5) * 0.06, on = speed * (0.1 + random.nextDouble() * 0.3);
			ctx.drop(x + headX * along + rightX * off, y + 0.03 + random.nextDouble() * 0.06, z + headZ * along + rightZ * off,
					rightX * far + headX * on + ctx.jitter(), 0.1 + speed * (0.14 + random.nextDouble() * 0.22), rightZ * far + headZ * on + ctx.jitter(), y);
		}
		// Off the edge of skis that are turned or slid on, all along them: as fast as they slip, and the faster the higher.
		double push = Mth.clamp(slip, 0.05 + Math.abs(state.turn) / 14 * speed * 0.1, THROWN_MOST);
		for (int i = ctx.count(Math.min(SIDE_MOST, carve * 3) * ctx.drops()); i > 0; i--) {
			double along = random.nextDouble() * 1.5 - 0.5, off = out * 0.2 + (random.nextDouble() - 0.5) * 0.25;
			double far = out * (0.05 + push * (0.5 + random.nextDouble() * 0.8)), on = speed * random.nextDouble() * 0.3;
			ctx.drop(x + headX * along + rightX * off, y + 0.03 + random.nextDouble() * 0.06, z + headZ * along + rightZ * off,
					rightX * far + headX * on + ctx.jitter(), 0.08 + push * (0.35 + random.nextDouble() * 0.6), rightZ * far + headZ * on + ctx.jitter(), y);
		}
		if (ctx.hot()) {
			// Sparks, which are too light to fall: they go up from where the skis were, and go out.
			for (int i = ctx.count(Math.min(SPARKS_MOST, speed * 3) * ctx.drops()); i > 0; i--) {
				double along = random.nextDouble() * 1.6 - 1, off = (random.nextDouble() - 0.5) * 0.7, on = speed * random.nextDouble() * 0.4;
				ctx.spark(x + headX * along + rightX * off, y + 0.05 + random.nextDouble() * 0.3, z + headZ * along + rightZ * off,
						headX * on + ctx.jitter() * 3, 0.04 + random.nextDouble() * 0.08, headZ * on + ctx.jitter() * 3, y);
			}
		}

		// The foam of it, which is left where the tails were, and goes out to either side from there: a wake, as a boat has.
		for (int i = ctx.count(Math.min(FOAM_MOST, 0.6 + speed) * ctx.foam()); i > 0; i--) {
			double side = random.nextBoolean() ? 1 : -1;
			double along = -0.3 - random.nextDouble() * 0.5, off = side * (0.2 + random.nextDouble() * 0.15);
			double far = side * (0.025 + speed * 0.035) + out * Math.min(0.05, carve * 0.01), on = speed * 0.12;
			ctx.foam(FOAM, x + headX * along + rightX * off, y, z + headZ * along + rightZ * off, rightX * far + headX * on, rightZ * far + headZ * on,
					(float) (0.45 + speed * 0.3 + random.nextDouble() * 0.2), FOAM_GROWS, 0.55F + random.nextFloat() * 0.25F, FOAM_LIFE + random.nextInt(FOAM_LONGER));
		}
		// And the finest of it, which hangs where the plume was.
		for (int i = ctx.count(Math.min(MIST_MOST, fast * 0.5 + carve * 0.05) * ctx.foam()); i > 0; i--) {
			double along = -0.5 - random.nextDouble() * 0.6, off = (random.nextDouble() - 0.5) * 0.5, on = speed * (0.15 + random.nextDouble() * 0.15);
			ctx.mist(x + headX * along + rightX * off, y + 0.25 + random.nextDouble() * 0.35, z + headZ * along + rightZ * off,
					headX * on + ctx.jitter(), 0.015 + random.nextDouble() * 0.02, headZ * on + ctx.jitter(),
					(float) (0.35 + speed * 0.3 + random.nextDouble() * 0.12), 0.22F + random.nextFloat() * 0.1F, MIST_LIFE + random.nextInt(MIST_LONGER));
		}
	}

	/**
	 * What flies when a skier comes down on water or lava: a crown of it, out all around and on the way they
	 * go, and a ring on the top of it that goes out from where they came down.
	 *
	 * @param hard how hard they came down, from 0 to 1
	 */
	public static void landed(Player player, RiderState state, Surface surface, double x, double y, double z, float hard) {
		Context ctx = ready(player, surface, x, y, z);
		if (ctx == null) {
			return;
		}
		RandomSource random = ctx.random();
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double onX = -Mth.sin(yaw) * Math.min(FAST, state.speed) * 0.5, onZ = Mth.cos(yaw) * Math.min(FAST, state.speed) * 0.5;
		for (int i = ctx.count((10 + hard * 30) * ctx.drops()); i > 0; i--) {
			double angle = random.nextDouble() * Math.PI * 2, out = 0.06 + random.nextDouble() * 0.2 * (0.5 + hard);
			ctx.drop(x + Math.cos(angle) * 0.4, y + 0.05, z + Math.sin(angle) * 0.4,
					Math.cos(angle) * out + onX, 0.12 + random.nextDouble() * (0.12 + 0.3 * hard), Math.sin(angle) * out + onZ, y);
		}
		for (int i = ctx.count((4 + hard * 6) * ctx.foam()); i > 0; i--) {
			double angle = random.nextDouble() * Math.PI * 2, out = 0.04 + random.nextDouble() * 0.05 * (0.5 + hard);
			ctx.foam(FOAM, x + Math.cos(angle) * 0.5, y, z + Math.sin(angle) * 0.5, Math.cos(angle) * out + onX * 0.3, Math.sin(angle) * out + onZ * 0.3,
					0.5F + hard * 0.4F + random.nextFloat() * 0.2F, FOAM_GROWS, 0.6F + random.nextFloat() * 0.2F, FOAM_LIFE + random.nextInt(FOAM_LONGER));
		}
		ctx.foam(RIPPLE, x, y, z, onX * 0.3, onZ * 0.3, 1 + hard, RING_GROWS, 0.8F, FOAM_LIFE + FOAM_LONGER);
		for (int i = ctx.count((2 + hard * 4) * ctx.foam()); i > 0; i--) {
			double angle = random.nextDouble() * Math.PI * 2, out = 0.05 + random.nextDouble() * 0.1 * (0.5 + hard);
			ctx.mist(x + Math.cos(angle) * 0.4, y + 0.25 + random.nextDouble() * 0.3, z + Math.sin(angle) * 0.4,
					Math.cos(angle) * out + onX * 0.6, 0.02 + random.nextDouble() * 0.04, Math.sin(angle) * out + onZ * 0.6,
					0.4F + hard * 0.35F + random.nextFloat() * 0.1F, 0.25F + random.nextFloat() * 0.1F, MIST_LIFE + random.nextInt(MIST_LONGER));
		}
		if (ctx.hot()) {
			// The lava spits, as it does of itself: which is the game's own to show, and as much of it as the player wants.
			for (int i = ctx.count((1 + hard * 3) * ctx.drops()); i > 0; i--) {
				ctx.level().addParticle(ParticleTypes.LAVA, x + (random.nextDouble() - 0.5) * 0.8, y + 0.1, z + (random.nextDouble() - 0.5) * 0.8, 0, 0, 0);
			}
		}
	}

	/**
	 * A drop that was thrown: it flies, and where it is back down to as high as it was thrown from it is of the
	 * water again. A drop of lava is alight, and cools as it flies, from yellow to red to next to black. A spark
	 * is one that hardly falls, and is soon out.
	 */
	private static final class Drop extends TextureSheetParticle {
		private final int light;
		private final double floor;
		private final boolean hot, spark;

		Drop(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, TextureAtlasSprite sprite, int light, double floor, boolean hot, boolean spark,
				float red, float green, float blue) {
			super(level, x, y, z);
			this.xd = xd;
			this.yd = yd;
			this.zd = zd;
			this.light = light;
			this.floor = floor;
			this.hot = hot;
			this.spark = spark;
			setSprite(sprite);
			friction = spark ? SPARK_KEPT : KEPT;
			quadSize = DROP_SIZE * (spark ? 0.5F : 0.7F + random.nextFloat() * 0.7F);
			lifetime = spark ? DROP_LIFE / 2 + random.nextInt(DROP_LIFE / 2) : DROP_LIFE;
			roll = oRoll = random.nextInt(4) * Mth.HALF_PI;
			setColor(red, green, blue);
			if (hot) {
				cool();
			}
		}

		/** A drop has cooled by the time it is down again, and a spark by the time it is out. */
		private void cool() {
			float through = Math.min(1, age / (lifetime * (spark ? 1 : 0.6F))), left = 1 - through;
			setColor(1 - 0.5F * through * through, 0.15F + 0.8F * left * left, 0.5F * left * left * left);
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
			yd -= spark ? SPARK_FALLS : FALLS;
			xd *= friction;
			yd *= friction;
			zd *= friction;
			setPos(x + xd, y + yd, z + zd);
			if (yd < 0 && y < floor) {
				remove();
			} else if (hot) {
				cool();
			}
		}

		@Override
		public float getQuadSize(float partialTick) {
			return quadSize * Mth.clamp((lifetime - age - partialTick) / DWINDLES, 0, 1);
		}

		@Override
		protected int getLightColor(float partialTick) {
			return light;
		}

		@Override
		public ParticleRenderType getRenderType() {
			return ParticleRenderType.PARTICLE_SHEET_OPAQUE;
		}
	}

	/**
	 * A piece of foam, flat on the water. It drifts on a little the way it was sent, spreads out, and thins to
	 * nothing. On lava it is a scar, where the crust was broken and what is under it shows: bright, and then
	 * dark again as it closes.
	 */
	private static final class Foam extends Particle {
		private final TextureAtlasSprite sprite;
		private final int light;
		private final float size, grows, thick, alongX, alongZ;
		private final boolean hot;

		Foam(ClientLevel level, double x, double y, double z, double xd, double zd, TextureAtlasSprite sprite, int light, float size, float grows, float thick, int life,
				boolean hot, float red, float green, float blue) {
			super(level, x, y, z);
			this.xd = xd;
			this.yd = 0;
			this.zd = zd;
			this.sprite = sprite;
			this.light = light;
			this.size = size;
			this.grows = grows;
			this.thick = thick;
			this.hot = hot;
			lifetime = life;
			hasPhysics = false;
			// Turned any way round, and for whoever asks whether it is in sight as big as it gets.
			float turned = random.nextFloat() * Mth.TWO_PI;
			alongX = Mth.cos(turned) / 2;
			alongZ = Mth.sin(turned) / 2;
			setSize(size * (1 + grows) * 1.5F, 0.1F);
			setColor(red, green, blue);
		}

		@Override
		public void tick() {
			xo = x;
			zo = z;
			if (age++ >= lifetime) {
				remove();
				return;
			}
			xd *= FOAM_KEPT;
			zd *= FOAM_KEPT;
			setPos(x + xd, y, z + zd);
		}

		@Override
		public void render(VertexConsumer buffer, Camera camera, float partialTick) {
			float through = Mth.clamp((age + partialTick) / lifetime, 0, 1), left = 1 - through;
			float shown = thick * Math.min(1, (age + partialTick) / COMES) * (1 - through * through);
			if (shown < 0.02F) {
				return;
			}
			float red = rCol, green = gCol, blue = bCol;
			if (hot) {
				red = 0.45F + 0.55F * left;
				green = 0.08F + 0.85F * left * left;
				blue = 0.5F * left * left * left;
			}
			Vec3 eye = camera.getPosition();
			float offX = (float) (Mth.lerp(partialTick, xo, x) - eye.x), offY = (float) (y - eye.y), offZ = (float) (Mth.lerp(partialTick, zo, z) - eye.z);
			// Quickly at first, and then hardly any more.
			float wide = size * (1 + grows * (1 - left * left)), ax = alongX * wide, az = alongZ * wide;
			float u0 = sprite.getU0(), u1 = sprite.getU1(), v0 = sprite.getV0(), v1 = sprite.getV1();
			// Its four corners, round the way that has it seen from above.
			buffer.addVertex(offX - ax + az, offY, offZ - az - ax).setUv(u0, v0).setColor(red, green, blue, shown).setLight(light);
			buffer.addVertex(offX - ax - az, offY, offZ - az + ax).setUv(u0, v1).setColor(red, green, blue, shown).setLight(light);
			buffer.addVertex(offX + ax - az, offY, offZ + az + ax).setUv(u1, v1).setColor(red, green, blue, shown).setLight(light);
			buffer.addVertex(offX + ax + az, offY, offZ + az - ax).setUv(u1, v0).setColor(red, green, blue, shown).setLight(light);
		}

		@Override
		public ParticleRenderType getRenderType() {
			return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
		}
	}

	/** The finest of what is thrown up, or the smoke of it, which hangs where it was thrown: it drifts on a little, spreads out, and thins to nothing. */
	private static final class Mist extends TextureSheetParticle {
		private final int light;
		private final float thick;

		Mist(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, TextureAtlasSprite sprite, int light, float size, float thick, int life,
				float red, float green, float blue) {
			super(level, x, y, z);
			this.xd = xd;
			this.yd = yd;
			this.zd = zd;
			this.light = light;
			this.thick = thick;
			setSprite(sprite);
			quadSize = size;
			lifetime = life;
			roll = oRoll = random.nextInt(4) * Mth.HALF_PI;
			alpha = 0;
			setColor(red, green, blue);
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
			xd *= MIST_KEPT;
			yd *= MIST_KEPT;
			zd *= MIST_KEPT;
			setPos(x + xd, y + yd, z + zd);
		}

		/** How far through its time it is, from 0 to 1. */
		private float through(float partialTick) {
			return Mth.clamp((age + partialTick) / lifetime, 0, 1);
		}

		@Override
		public void render(VertexConsumer buffer, Camera camera, float partialTick) {
			// It is there for most of its time, and goes at the last.
			float through = through(partialTick);
			alpha = thick * Math.min(1, (age + partialTick) / COMES) * (1 - through * through);
			super.render(buffer, camera, partialTick);
		}

		@Override
		public float getQuadSize(float partialTick) {
			// Quickly at first, and then hardly any more.
			float left = 1 - through(partialTick);
			return quadSize * (1 + MIST_GROWS * (1 - left * left));
		}

		@Override
		protected int getLightColor(float partialTick) {
			return light;
		}

		@Override
		public ParticleRenderType getRenderType() {
			return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
		}
	}
}
