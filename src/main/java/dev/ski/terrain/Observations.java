package dev.ski.terrain;

import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.concurrent.atomic.AtomicLong;

import dev.ski.core.route.Route;
import dev.ski.core.terrain.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Exact column observations, owned by the loaded chunk and accessed only on its world thread. */
public final class Observations {
	/** Implemented on loaded chunks; unloading the chunk also releases its observations. */
	public interface Chunk {
		Observations ski$observations();
	}

	/** Changes to a section, including a replacement from a network packet, invalidate observations. */
	public interface Section {
		long ski$revision();
	}

	private static final AtomicLong TAGS = new AtomicLong();
	private static final ThreadLocal<Profiles> PROFILES = ThreadLocal.withInitial(Profiles::new);
	private final float[] height = new float[256];
	private final byte[] kind = new byte[256], surface = new byte[256];
	private final BitSet valid = new BitSet(256);
	private LevelChunkSection[] sections;
	private long[] revisions;
	private long tags = -1;
	private Profiles profiles;

	/** Registry tag reloads can change snow, grass, leaves and logs without changing any block state. */
	public static void tagsChanged() {
		TAGS.incrementAndGet();
	}

	public static Observations prepare(Level level, ChunkAccess chunk) {
		// Custom chunk implementations and debug worlds may synthesize states rather than read sections.
		if (level.isDebug() || chunk.getClass() != LevelChunk.class || !(chunk instanceof Chunk tracked)) return null;
		Observations observed = tracked.ski$observations();
		LevelChunkSection[] sections = chunk.getSections();
		long tags = TAGS.get();
		boolean changed = observed.tags != tags;
		if (observed.sections == null || observed.sections.length != sections.length) {
			observed.sections = new LevelChunkSection[sections.length];
			observed.revisions = new long[sections.length];
			changed = true;
		}
		for (int section = 0; section < sections.length; section++) {
			if (!(sections[section] instanceof Section trackedSection)) return null;
			long revision = trackedSection.ski$revision();
			changed |= observed.sections[section] != sections[section] || observed.revisions[section] != revision;
			observed.sections[section] = sections[section];
			observed.revisions[section] = revision;
		}
		if (changed) observed.valid.clear();
		observed.tags = tags;
		observed.profiles = PROFILES.get();
		observed.profiles.update(tags);
		return observed;
	}

	/** Copy a sample, computing it only if this column has not been seen since its chunk last changed. */
	public boolean read(Level level, ChunkAccess chunk, BlockPos.MutableBlockPos pos, int x, int z,
			float[] heights, byte[] kinds, byte[] surfaces, int cell) {
		int column = (x & 15) + (z & 15) * 16;
		boolean reused = valid.get(column);
		if (!reused) {
			height[column] = 0;
			kind[column] = Route.UNSEEN;
			surface[column] = (byte) Surface.NONE.ordinal();
			if (scan(level, chunk, pos, x, z, column)) valid.set(column);
		}
		heights[cell] = height[column];
		kinds[cell] = kind[column];
		surfaces[cell] = surface[column];
		return reused;
	}

	public void clear() {
		valid.clear();
	}

	private boolean scan(Level level, ChunkAccess chunk, BlockPos.MutableBlockPos pos, int x, int z, int cell) {
		Profile air = profiles.at(Blocks.AIR.defaultBlockState()), above = air;
		int roof = Integer.MAX_VALUE;
		boolean trunk = false, reusable = true;
		for (int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 2, bottom = level.getMinBuildHeight(); y >= bottom; y--) {
			int section = chunk.getSectionIndex(y);
			if (section >= sections.length || sections[section].hasOnlyAir()) {
				// LevelChunk returns ordinary air throughout these sections. Skip all sixteen empty heights.
				above = air;
				y = (y & ~15);
				continue;
			}
			BlockState state = sections[section].getBlockState(x & 15, y & 15, z & 15);
			Profile block = profiles.at(state);
			if (block.air) {
				above = block;
				continue;
			}
			if (block.leaves || block.log) {
				roof = y;
				trunk |= block.log;
				above = air;
				continue;
			}
			if (block.wet) {
				height[cell] = y + 1;
				kind[cell] = Route.WET;
				return reusable;
			}
			double high = block.height;
			if (block.dynamic) {
				// Position- or block-entity-dependent shapes must be queried again even in an unchanged chunk.
				reusable = false;
				VoxelShape shape = state.getCollisionShape(level, pos.set(x, y, z));
				high = shape.isEmpty() ? Double.NEGATIVE_INFINITY : WorldGround.level(shape);
			}
			if (high == Double.NEGATIVE_INFINITY) {
				above = block;
				continue;
			}
			height[cell] = (float) (y + high);
			surface[cell] = above.surface != Surface.NONE.ordinal() ? above.surface : block.surface;
			kind[cell] = trunk || roof < y + 3 ? Route.TREE : Route.OPEN;
			return reusable;
		}
		return reusable;
	}

	private record Profile(boolean air, boolean leaves, boolean log, boolean wet, boolean dynamic, double height, byte surface) {}

	/** Block states are immutable. Fixed collision heights and classifications need to be computed once. */
	private static final class Profiles {
		private final IdentityHashMap<BlockState, Profile> blocks = new IdentityHashMap<>();
		private long tags = -1;

		void update(long tags) {
			if (this.tags != tags) {
				blocks.clear();
				this.tags = tags;
			}
		}

		Profile at(BlockState state) {
			Profile known = blocks.get(state);
			if (known != null) return known;
			boolean air = state.isAir(), leaves = state.is(BlockTags.LEAVES), log = state.is(BlockTags.LOGS);
			boolean wet = !state.getFluidState().isEmpty(), powder = state.is(Blocks.POWDER_SNOW);
			boolean dynamic = !powder && state.getBlock().hasDynamicShape();
			double high = Double.NEGATIVE_INFINITY;
			if (powder) high = 1;
			else if (!air && !leaves && !log && !wet && !dynamic) {
				VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
				if (!shape.isEmpty()) high = WorldGround.level(shape);
			}
			Profile block = new Profile(air, leaves, log, wet, dynamic, high, (byte) Terrain.surface(state).ordinal());
			blocks.put(state, block);
			return block;
		}
	}
}
