package dev.ski.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import dev.ski.SkiObservations;
import net.minecraft.world.level.chunk.LevelChunk;

/** Keep observations with their loaded chunk, avoiding a global cache that retains unloaded worlds. */
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin implements SkiObservations.Chunk {
	@Unique
	private SkiObservations ski$observations;

	@Override
	public SkiObservations ski$observations() {
		if (ski$observations == null) ski$observations = new SkiObservations();
		return ski$observations;
	}
}
