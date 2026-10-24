package dev.ski.mixin.client;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.ski.client.render.GearModel;
import net.minecraft.client.renderer.LevelRenderer;

/** Keeps the standalone skis from duplicating the skis of a body drawn in first person. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
	@Inject(method = "renderLevel", at = @At(value = "FIELD",
			target = "Lnet/minecraft/client/renderer/LevelRenderer;renderedEntities:I", opcode = Opcodes.PUTFIELD, ordinal = 0))
	private void ski$beginWorldRender(CallbackInfo ci) {
		GearModel.beginWorldRender();
	}
}
