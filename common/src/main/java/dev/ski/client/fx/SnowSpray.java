package dev.ski.client.fx;

import org.jetbrains.annotations.Nullable;

import com.mojang.blaze3d.vertex.VertexConsumer;

import dev.ski.Ski;
import dev.ski.client.config.ClientConfig;
import dev.ski.rider.Gear;
import dev.ski.rider.RiderState;
import dev.ski.terrain.Terrain;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The snow that skis throw up. Skis that are slid on sideways push it off the way they slide, in a sheet that
 * goes up and out and comes down again, and one that is slid on fast shovels it on before it; skis in a
 * snowplough push it ahead and to either side; and in deep snow it flies whatever they do. The finest of it
 * hangs in the air behind.
 *
 * <p>All of it is this client's own, made and moved here: nothing of it is known to the server or to the
 * game's list of particles, and it is drawn with pictures that are asked for by name. There is less of it
 * the less the player wants of particles, and the further off it is thrown.
 */
public final class SnowSpray {
	private static final ResourceLocation[] GRAINS = named("snow_", 4), DUST = named("snow_dust_", 4);
	/** What the game has of its own to draw them with, should ours not be there. */
	private static final ResourceLocation GRAIN_ELSE = ResourceLocation.withDefaultNamespace("generic_1"), DUST_ELSE = ResourceLocation.withDefaultNamespace("generic_7");

	/**
	 * Up to this far from the eye all of it is there. From there on it thins out, to none where it is too
	 * small to be made out: which for the grains is nearer by than for the dust.
	 */
	private static final double NEAR = 16, GRAINS_SEEN = 48, DUST_SEEN = 96;
	/** How much of it there is where the player has asked for fewer particles, and for as few as can be. */
	private static final double FEWER = 0.5, FEWEST = 0.2;
	/**
	 * The most grains in a tick that are thrown to the side, pushed ahead, and run through; and the most puffs
	 * of dust in all, which are few and big, and stay: a skier who turns has some eight of them about.
	 */
	private static final double SIDE_MOST = 9, AHEAD_MOST = 7, RUN_MOST = 4, DUST_MOST = 0.7;
	/** Snow is not thrown faster than this, however fast the skis slide: it is light, and the air stops it. */
	private static final double THROWN_MOST = 0.4;
	/** Skis that go sideways by less than this in a tick are not seen to: which way a turn throws the snow is then told by the turn. */
	private static final double SLIPS = 0.005;
	/** Any faster than this throws up no more than this does. */
	private static final double FAST = 1.2;

	/** How fast a grain falls, in blocks per tick per tick, and the least and the most of its speed that the air leaves it each tick. */
	private static final double FALLS = 0.03;
	private static final float KEPT_LEAST = 0.9F, KEPT_MOST = 0.96F;
	/** How long a grain is there at the most, in ticks, and for how many of them at the last it dwindles. */
	private static final int GRAIN_LIFE = 20, DWINDLES = 4;
	/** Half the width of a grain's picture, in blocks. */
	private static final float GRAIN_SIZE = 0.06F;
	/** How much of its speed the air leaves a puff of dust each tick, how fast it sinks, and how much wider it gets than it was. */
	private static final float DUST_KEPT = 0.88F, DUST_SINKS = 0.0004F, DUST_GROWS = 1.5F;
	/** For how many ticks a puff of dust comes to be seen, and is not there all at once. */
	private static final float DUST_COMES = 3;
	/** How long a puff of dust hangs at the least, in ticks, and how much longer it may; and the same in deep snow. */
	private static final int DUST_LIFE = 32, DUST_LONGER = 20, DUST_LIFE_DEEP = 44, DUST_LONGER_DEEP = 28;

	/** Where a grain is, to look at what is there: one of these does for all of them, which are moved one after another. */
	private static final BlockPos.MutableBlockPos AT = new BlockPos.MutableBlockPos();

	/** Set by {@link #ready} for what is thrown after it: the share of the grains and of the dust that there is to be, and what to make them with. */
	private static double grains, dust;
	@Nullable
	private static ClientLevel level;
	@Nullable
	private static TextureAtlas sheet;
	private static int light;
	private static RandomSource random = RandomSource.create();

	private SnowSpray() {
	}

	private static ResourceLocation[] named(String name, int count) {
		ResourceLocation[] names = new ResourceLocation[count];
		for (int i = 0; i < count; i++) {
			names[i] = Ski.id(name + i);
		}
		return names;
	}

	/** How much there is to be of the snow that skis throw up and of what they leave in it, of what there is by default: as much as the player wants of it, and of particles. */
	static double share() {
		return ClientConfig.snow / 100.0 * switch (Minecraft.getInstance().options.particles().get()) {
			case ALL -> 1;
			case DECREASED -> FEWER;
			default -> FEWEST;
		};
	}

	/**
	 * Looks at how much snow a skier is to be seen to throw, which is none if they are too far off, and at how
	 * light it is where they are: snow that is thrown does not get far enough for that to be looked at again.
	 */
	private static boolean ready(Player player, double x, double y, double z) {
		Minecraft minecraft = Minecraft.getInstance();
		if (ClientConfig.snow <= 0 || !(player.level() instanceof ClientLevel around)
				|| !(minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_PARTICLES) instanceof TextureAtlas atlas)) {
			return false;
		}
		double share = share();
		double far = Math.sqrt(minecraft.gameRenderer.getMainCamera().getPosition().distanceToSqr(x, y, z));
		grains = share * Mth.clamp((GRAINS_SEEN - far) / (GRAINS_SEEN - NEAR), 0, 1);
		dust = share * Mth.clamp((DUST_SEEN - far) / (DUST_SEEN - NEAR), 0, 1);
		if (dust <= 0) {
			return false;
		}
		level = around;
		sheet = atlas;
		random = player.getRandom();
		// Where the skier's middle is, and not their feet, which may be in the snow.
		light = LevelRenderer.getLightColor(around, player.blockPosition().above());
		return true;
	}

	/** So many, of which what is less than one is one for that much of the time. */
	private static int count(double many) {
		return Mth.floor(many + random.nextDouble());
	}

	private static double jitter() {
		return (random.nextDouble() - 0.5) * 0.03;
	}

	private static TextureAtlasSprite sprite(ResourceLocation[] names, ResourceLocation otherwise) {
		TextureAtlasSprite sprite = sheet.getSprite(names[random.nextInt(names.length)]);
		return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation()) ? sheet.getSprite(otherwise) : sprite;
	}

	private static void grain(double x, double y, double z, double xd, double yd, double zd, float size) {
		Minecraft.getInstance().particleEngine.add(new Grain(level, x, y, z, xd, yd, zd, sprite(GRAINS, GRAIN_ELSE), light, size));
	}

	private static void dust(double x, double y, double z, double xd, double yd, double zd, float size, float thick, int life) {
		Minecraft.getInstance().particleEngine.add(new Dust(level, x, y, z, xd, yd, zd, sprite(DUST, DUST_ELSE), light, size, thick, life));
	}

	/**
	 * What a skier throws up in a tick on snow or ice, from where they are on top of it.
	 *
	 * <p>Of the player of this client it is known how fast the skis slip and whether they brake. Of anyone else
	 * there is only how they are seen to move, and what they throw is made out from that as well as it can be.
	 */
	public static void thrown(Player player, RiderState state, Terrain.Surface surface, double x, double y, double z) {
		if (!ready(player, x, y, z)) {
			return;
		}
		boolean powder = surface == Terrain.Surface.POWDER, ice = surface == Terrain.Surface.ICE, board = state.gear == Gear.BOARD;
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw), rightX = -headZ, rightZ = headX;
		double speed = Math.min(FAST, state.speed);
		// The snow is pushed the way the skis go sideways, which at the least is to the outside of a turn.
		double across = (player.getX() - player.xo) * rightX + (player.getZ() - player.zo) * rightZ;
		double slip = Math.min(FAST, Math.max(state.skid, Math.abs(across)));
		double out = player.isLocalPlayer() && Math.abs(across) > SLIPS ? Math.signum(across) : -Math.signum(state.turn);
		// Ice gives up little, and what there is of deep snow is all loose.
		double loose = powder ? 1.5 : ice ? 0.4 : 1;
		float size = ice ? 0.7F : 1;
		// Skis that go sideways are no snowplough, though they brake: they push with their edges, and all to the one side.
		// Nor has a board one at all.
		double carve = out == 0 ? 0 : slip * 8 + Math.abs(state.turn) / 14 * speed * 2, plough = state.braking && !board ? Math.max(0, speed - slip) * 4 : 0;

		// Off the edge of the skis, all along them: as fast as they slip, and the faster the higher. An edge that is
		// slid on faster than snow is thrown has what is before it to take along, which is shovelled, and goes on
		// ahead of it for as long as the air lets it: it is not left behind where it lay.
		double push = Mth.clamp(slip, 0.05 + Math.abs(state.turn) / 14 * speed * 0.1, THROWN_MOST), shoved = Math.max(0, slip - push);
		for (int i = count(Math.min(SIDE_MOST, carve * 2.5 * loose) * grains); i > 0; i--) {
			// Skis reach further ahead of a skier than behind them, and a board as far either way.
			double along = board ? (random.nextDouble() - 0.5) * 1.6 : random.nextDouble() * 1.5 - 0.5, off = out * 0.15 + (random.nextDouble() - 0.5) * 0.25;
			double far = out * (push * (0.4 + random.nextDouble() * 0.7) + shoved * (0.6 + random.nextDouble() * 0.7)), on = speed * random.nextDouble() * 0.15;
			grain(x + headX * along + rightX * off, y + 0.03 + random.nextDouble() * 0.08, z + headZ * along + rightZ * off,
					rightX * far + headX * on + jitter(), 0.05 + push * (0.25 + random.nextDouble() * 0.5) + shoved * random.nextDouble() * 0.15,
					rightZ * far + headZ * on + jitter(), size);
		}
		// Off the two skis of a snowplough, which have their tips together and their tails apart: ahead, and out to either side.
		for (int i = count(Math.min(AHEAD_MOST, plough * 2 * loose) * grains); i > 0; i--) {
			double side = random.nextBoolean() ? 1 : -1, back = random.nextDouble();
			double along = 0.9 - 1.3 * back, off = side * (0.12 + 0.22 * back);
			double far = side * speed * (0.15 + random.nextDouble() * 0.35), on = speed * (0.25 + random.nextDouble() * 0.3);
			grain(x + headX * along + rightX * off, y + 0.03 + random.nextDouble() * 0.08, z + headZ * along + rightZ * off,
					rightX * far + headX * on + jitter(), 0.05 + speed * (0.08 + random.nextDouble() * 0.25), rightZ * far + headZ * on + jitter(), size);
		}
		// And what skis only run through: in deep snow a wave of it to either side, on a piste next to nothing.
		double spread = powder ? 0.15 : 0.05, carried = powder ? 0.4 : 0.15, high = powder ? 0.22 : 0.08;
		for (int i = count(Math.min(RUN_MOST, powder ? speed * 5 : ice ? 0 : speed * 0.5) * grains); i > 0; i--) {
			double side = random.nextBoolean() ? 1 : -1;
			double along = random.nextDouble() * (powder ? 1.4 : 0.5) - 0.5, off = side * (0.1 + random.nextDouble() * 0.15);
			double far = side * (0.02 + speed * random.nextDouble() * spread), on = speed * random.nextDouble() * carried;
			grain(x + headX * along + rightX * off, y + 0.03 + random.nextDouble() * 0.08, z + headZ * along + rightZ * off,
					rightX * far + headX * on + jitter(), 0.04 + speed * random.nextDouble() * high, rightZ * far + headZ * on + jitter(), size);
		}
		if (ice) {
			return;
		}

		// The dust of it, which goes the same ways and not as far: of what is thrown, of what is pushed, and of what is run through.
		double thrown = Math.min(0.5, carve * 0.25 * loose), pushed = Math.min(0.5, plough * 0.15 * loose);
		double run = powder ? Math.min(0.5, speed * 0.6) : Math.max(0, speed - 0.3) * 0.2;
		double less = dust * Math.min(1, DUST_MOST / (thrown + pushed + run + 1.0E-9));
		for (int i = count(thrown * less); i > 0; i--) {
			double along = board ? (random.nextDouble() - 0.5) * 1.4 : random.nextDouble() * 1.2 - 0.4, off = out * (0.2 + random.nextDouble() * 0.2);
			// What is shovelled rolls up before the edge, about as fast as that comes on.
			double far = out * (push * (0.3 + random.nextDouble() * 0.3) + shoved * (0.9 + random.nextDouble() * 0.4));
			dust(x + headX * along + rightX * off, y + 0.2 + random.nextDouble() * 0.2, z + headZ * along + rightZ * off,
					rightX * far + jitter(), 0.02 + push * random.nextDouble() * 0.15 + shoved * random.nextDouble() * 0.08, rightZ * far + jitter(),
					(float) (0.28 + push * 0.6 + random.nextDouble() * 0.12), 0.4F + random.nextFloat() * 0.15F, DUST_LIFE + random.nextInt(DUST_LONGER));
		}
		for (int i = count(pushed * less); i > 0; i--) {
			double along = 0.2 + random.nextDouble() * 0.6, off = (random.nextDouble() - 0.5) * 0.6;
			double far = Math.signum(off) * speed * random.nextDouble() * 0.2, on = speed * (0.25 + random.nextDouble() * 0.2);
			dust(x + headX * along + rightX * off, y + 0.2 + random.nextDouble() * 0.2, z + headZ * along + rightZ * off,
					rightX * far + headX * on + jitter(), 0.02 + speed * random.nextDouble() * 0.06, rightZ * far + headZ * on + jitter(),
					(float) (0.28 + speed * 0.25 + random.nextDouble() * 0.12), 0.4F + random.nextFloat() * 0.15F, DUST_LIFE + random.nextInt(DUST_LONGER));
		}
		for (int i = count(run * less); i > 0; i--) {
			double along = -0.2 - random.nextDouble() * 0.5, off = (random.nextDouble() - 0.5) * (powder ? 0.7 : 0.4), on = speed * random.nextDouble() * (powder ? 0.3 : 0.15);
			dust(x + headX * along + rightX * off, y + 0.15 + random.nextDouble() * (powder ? 0.35 : 0.15), z + headZ * along + rightZ * off,
					headX * on + jitter(), 0.01 + random.nextDouble() * (powder ? 0.04 : 0.02), headZ * on + jitter(),
					(float) ((powder ? 0.4 : 0.22) + speed * 0.12 + random.nextDouble() * 0.1), powder ? 0.4F + random.nextFloat() * 0.15F : 0.3F + random.nextFloat() * 0.1F,
					powder ? DUST_LIFE_DEEP + random.nextInt(DUST_LONGER_DEEP) : DUST_LIFE + random.nextInt(DUST_LONGER));
		}
	}

	/**
	 * What flies when a skier comes down on snow, or runs into something on it: out all around, and on the way they go.
	 *
	 * @param hard how hard they came down, from 0 to 1
	 */
	public static void landed(Player player, RiderState state, boolean powder, double x, double y, double z, float hard) {
		if (!ready(player, x, y, z)) {
			return;
		}
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double onX = -Mth.sin(yaw) * Math.min(FAST, state.speed) * 0.5, onZ = Mth.cos(yaw) * Math.min(FAST, state.speed) * 0.5;
		double loose = powder ? 1.4 : 1;
		for (int i = count((6 + hard * 22) * loose * grains); i > 0; i--) {
			double angle = random.nextDouble() * Math.PI * 2, out = 0.05 + random.nextDouble() * 0.15 * (0.5 + hard);
			grain(x + Math.cos(angle) * 0.4, y + 0.08, z + Math.sin(angle) * 0.4,
					Math.cos(angle) * out + onX, 0.05 + random.nextDouble() * (0.08 + 0.12 * hard), Math.sin(angle) * out + onZ, 1);
		}
		for (int i = count((2 + hard * 4) * loose * dust); i > 0; i--) {
			double angle = random.nextDouble() * Math.PI * 2, out = 0.05 + random.nextDouble() * 0.1 * (0.5 + hard);
			dust(x + Math.cos(angle) * 0.4, y + 0.2 + random.nextDouble() * 0.2, z + Math.sin(angle) * 0.4,
					Math.cos(angle) * out + onX * 0.6, 0.02 + random.nextDouble() * 0.03, Math.sin(angle) * out + onZ * 0.6,
					0.35F + hard * 0.3F + random.nextFloat() * 0.1F, 0.4F + random.nextFloat() * 0.15F, DUST_LIFE + random.nextInt(DUST_LONGER));
		}
	}

	/**
	 * A bit of snow that was thrown: it flies, the air slows it, and where it comes down it is of the ground
	 * again. It does not look for what it might run into on the way, which is most of what a particle costs.
	 */
	private static final class Grain extends TextureSheetParticle {
		private final int light;

		Grain(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, TextureAtlasSprite sprite, int light, float size) {
			super(level, x, y, z);
			this.xd = xd;
			this.yd = yd;
			this.zd = zd;
			this.light = light;
			setSprite(sprite);
			// The smaller, the sooner the air has stopped it.
			float big = random.nextFloat();
			quadSize = GRAIN_SIZE * size * (0.7F + big * 0.7F);
			friction = Mth.lerp(big, KEPT_LEAST, KEPT_MOST);
			lifetime = GRAIN_LIFE + random.nextInt(GRAIN_LIFE);
			roll = oRoll = random.nextInt(4) * Mth.HALF_PI;
			float bright = 0.9F + random.nextFloat() * 0.1F;
			setColor(bright, bright, bright);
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
			yd -= FALLS;
			xd *= friction;
			yd *= friction;
			zd *= friction;
			setPos(x + xd, y + yd, z + zd);
			// On the way up it may come out of the step that it was thrown from. It is the way down that ends on the ground.
			if (yd < 0) {
				BlockState in = level.getBlockState(AT.set(x, y, z));
				if (!in.isAir()) {
					VoxelShape shape = in.is(Blocks.POWDER_SNOW) ? Shapes.block() : in.getCollisionShape(level, AT);
					// As high as it is where the grain is, which not every block is all over.
					if (!shape.isEmpty() && y - AT.getY() < shape.max(Direction.Axis.Y, z - AT.getZ(), x - AT.getX())) {
						remove();
					}
				}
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

	/** The finest of the snow, which hangs where it was thrown: it drifts on a little, spreads out, and thins to nothing. */
	private static final class Dust extends TextureSheetParticle {
		private final int light;
		private final float thick;

		Dust(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, TextureAtlasSprite sprite, int light, float size, float thick, int life) {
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
			xd *= DUST_KEPT;
			yd = yd * DUST_KEPT - DUST_SINKS;
			zd *= DUST_KEPT;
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
			alpha = thick * Math.min(1, (age + partialTick) / DUST_COMES) * (1 - through * through);
			super.render(buffer, camera, partialTick);
		}

		@Override
		public float getQuadSize(float partialTick) {
			// Quickly at first, and then hardly any more.
			float left = 1 - through(partialTick);
			return quadSize * (1 + DUST_GROWS * (1 - left * left));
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
