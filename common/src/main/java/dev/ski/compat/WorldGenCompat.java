package dev.ski.compat;

import dev.ski.compat.alpine.AlpinePrediction;
import dev.ski.compat.tellus.TellusPrediction;
import dev.ski.route.Route;
import org.jetbrains.annotations.Nullable;

import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * The world generators of other mods that the ground can be guessed from. Each is read by reflection, so
 * none of them needs to be there to build or to run.
 */
public final class WorldGenCompat {
	private WorldGenCompat() {
	}

	/** Whether the ground of this generator is for one of the bridges here to guess, and not for vanilla's. */
	public static boolean claims(ChunkGenerator generator) {
		return TellusPrediction.supports(generator) || AlpinePrediction.supports(generator);
	}

	/** Null if the bridge cannot read this version of the mod: then nothing is guessed. */
	@Nullable
	public static Route.Guess guess(ChunkGenerator generator, RandomState random, int bottom, int top) {
		if (TellusPrediction.supports(generator)) return TellusPrediction.of(generator, bottom, top);
		if (AlpinePrediction.supports(generator)) return AlpinePrediction.of(generator, random, bottom, top);
		return null;
	}
}
