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
 * And it is here that the keys of the skier are read, before they are moved, and their sticks, if they have
 * any, when the keys that the game moves them by have been.
 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
	@Inject(method = "aiStep", at = @At("HEAD"))
	private void ski$keys(CallbackInfo ci) {
		SkiClient.keys((LocalPlayer) (Object) this);
	}

	@Inject(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/Input;tick(ZF)V", shift = At.Shift.AFTER))
	private void ski$sticks(CallbackInfo ci) {
		SkiClient.sticks((LocalPlayer) (Object) this);
	}

	@Inject(method = "updateAutoJump", at = @At("HEAD"), cancellable = true)
	private void ski$noAutoJump(CallbackInfo ci) {
		if (SkiState.of((LocalPlayer) (Object) this).skiing) {
			ci.cancel();
		}
	}
}
