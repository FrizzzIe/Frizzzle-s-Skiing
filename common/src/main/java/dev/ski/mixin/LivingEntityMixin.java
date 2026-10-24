package dev.ski.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.ski.rider.RiderHolder;
import dev.ski.rider.RiderState;
import net.minecraft.world.entity.LivingEntity;

/** Skis run up a step of a whole block: a slope made of blocks is nothing but such steps. */
@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {
	@ModifyReturnValue(method = "maxUpStep", at = @At("RETURN"))
	private float ski$stepUp(float step) {
		if (this instanceof RiderHolder player) {
			// Null while the player is still being constructed.
			RiderState state = player.ski$state();
			if (state != null && state.skiing) {
				return Math.max(step, 1.0F);
			}
		}
		return step;
	}
}
