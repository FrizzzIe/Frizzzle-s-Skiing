package dev.ski.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.ski.terrain.Observations;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;

/** A cheap revision counter for edits and bulk client packet updates. No scanning occurs in the hooks. */
@Mixin(LevelChunkSection.class)
public abstract class LevelChunkSectionMixin implements Observations.Section {
	@Unique
	private long ski$revision;

	@Override
	public long ski$revision() {
		return ski$revision;
	}

	@Inject(method = "setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;", at = @At("RETURN"))
	private void ski$changed(int x, int y, int z, BlockState state, boolean lock, CallbackInfoReturnable<BlockState> callback) {
		if (callback.getReturnValue() != state) ski$revision++;
	}

	@Inject(method = "read", at = @At("RETURN"))
	private void ski$received(FriendlyByteBuf buffer, CallbackInfo callback) {
		ski$revision++;
	}

	@Inject(method = "recalcBlockCounts", at = @At("RETURN"))
	private void ski$recounted(CallbackInfo callback) {
		// Bulk world editors can mutate the palette directly, then recount the section.
		ski$revision++;
	}
}
