package dev.ski.mixin.client;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.ski.client.camera.RiderCamera;
import dev.ski.client.input.Radio;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;

/**
 * Hands the camera to the skis after everyone else has had their say on it, and before the first thing is
 * made of it: the matrix that the world is drawn with. And has the sticks of a skier read before any of that.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
	@Shadow
	@Final
	private Camera mainCamera;

	@Inject(method = "render", at = @At("HEAD"))
	private void ski$readSticks(CallbackInfo ci) {
		Radio.frame();
	}

	@Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;rotation()Lorg/joml/Quaternionf;"))
	private void ski$moveCamera(CallbackInfo ci) {
		((RiderCamera) mainCamera).ski$apply(mainCamera.getPartialTickTime());
	}
}
