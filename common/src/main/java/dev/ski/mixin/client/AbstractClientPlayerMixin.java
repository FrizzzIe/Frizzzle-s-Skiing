package dev.ski.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.ski.SkiState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;

/** Speed widens the view, as sprinting does but as far as the speed goes. */
@Mixin(AbstractClientPlayer.class)
public abstract class AbstractClientPlayerMixin {
	@ModifyReturnValue(method = "getFieldOfViewModifier", at = @At("RETURN"))
	private float ski$rush(float modifier) {
		SkiState state = SkiState.of((AbstractClientPlayer) (Object) this);
		float amount = state.amount(1);
		if (amount <= 0) {
			return modifier;
		}
		float effects = Minecraft.getInstance().options.fovEffectScale().get().floatValue();
		return modifier * (1 + Math.min(0.22F, state.rush(1) * 0.14F) * amount * effects);
	}
}
