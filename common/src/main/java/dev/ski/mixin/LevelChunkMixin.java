package dev.ski.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import dev.ski.terrain.Observations;
import net.minecraft.world.level.chunk.LevelChunk;

/** Keep observations with their loaded chunk, avoiding a global cache that retains unloaded worlds. */
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin implements Observations.Chunk {
	@Unique
	private Observations ski$observations;

	@Override
	public Observations ski$observations() {
		if (ski$observations == null) ski$observations = new Observations();
		return ski$observations;
	}
}
