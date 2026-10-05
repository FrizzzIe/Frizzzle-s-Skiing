package dev.ski.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.ski.SkiState;
import dev.ski.client.SkiClient;
import net.minecraft.client.player.LocalPlayer;

/**
 * Skis go up a step by themselves, and a jump that the game throws in on top would send the skier flying.
 * And it is here that the keys of the skier are read, before they are moved.
 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
	@Inject(method = "aiStep", at = @At("HEAD"))
	private void ski$keys(CallbackInfo ci) {
		SkiClient.keys((LocalPlayer) (Object) this);
	}

	@Inject(method = "updateAutoJump", at = @At("HEAD"), cancellable = true)
	private void ski$noAutoJump(CallbackInfo ci) {
		if (SkiState.of((LocalPlayer) (Object) this).skiing) {
			ci.cancel();
		}
	}
}
