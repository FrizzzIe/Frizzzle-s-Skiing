package dev.ski.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.ski.rider.RiderState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;

/** Speed widens the view, as sprinting does but as far as the speed goes; and falling through the air widens it more, for the ground coming up. */
@Mixin(AbstractClientPlayer.class)
public abstract class AbstractClientPlayerMixin {
	@ModifyReturnValue(method = "getFieldOfViewModifier", at = @At("RETURN"))
	private float ski$rush(float modifier) {
		RiderState state = RiderState.of((AbstractClientPlayer) (Object) this);
		float amount = state.shown.amount(1);
		if (amount <= 0) {
			return modifier;
		}
		float effects = Minecraft.getInstance().options.fovEffectScale().get().floatValue();
		return modifier * (1 + (Math.min(0.22F, state.shown.rush(1) * 0.14F) + Math.min(0.08F, state.shown.fall(1) * 0.06F)) * amount * effects);
	}
}
