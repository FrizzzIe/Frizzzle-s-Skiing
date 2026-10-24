package dev.ski.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.ski.client.RiderClient;
import dev.ski.rider.RiderState;
import net.minecraft.client.player.LocalPlayer;

/**
 * Skis go up a step by themselves, and a jump that the game throws in on top would send the skier flying.
 * And it is here that the keys of the skier are read, before they are moved, and their sticks, if they have
 * any, when the keys that the game moves them by have been. And one whose eyes are turned for them is seen
 * to look where they have got to between two ticks, and not where they will have by the end of them.
 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
	@Inject(method = "aiStep", at = @At("HEAD"))
	private void ski$keys(CallbackInfo ci) {
		RiderClient.keys((LocalPlayer) (Object) this);
	}

	@Inject(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/Input;tick(ZF)V", shift = At.Shift.AFTER))
	private void ski$sticks(CallbackInfo ci) {
		RiderClient.sticks((LocalPlayer) (Object) this);
	}

	@ModifyReturnValue(method = "getViewYRot", at = @At("RETURN"))
	private float ski$looksRound(float yaw, float partialTick) {
		LocalPlayer player = (LocalPlayer) (Object) this;
		return yaw - RiderState.of(player).lookAhead(player, partialTick);
	}

	@Inject(method = "updateAutoJump", at = @At("HEAD"), cancellable = true)
	private void ski$noAutoJump(CallbackInfo ci) {
		if (RiderState.of((LocalPlayer) (Object) this).skiing) {
			ci.cancel();
		}
	}
}
