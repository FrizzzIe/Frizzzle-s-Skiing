package dev.ski.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.ski.terrain.Observations;
import net.minecraft.core.MappedRegistry;

/** Tag reloads must invalidate terrain classifications as well as fixed block-state profiles. */
@Mixin(MappedRegistry.class)
public abstract class MappedRegistryMixin {
	@Inject(method = {"bindTags", "resetTags"}, at = @At("RETURN"))
	private void ski$tagsChanged(CallbackInfo callback) {
		Observations.tagsChanged();
	}
}
