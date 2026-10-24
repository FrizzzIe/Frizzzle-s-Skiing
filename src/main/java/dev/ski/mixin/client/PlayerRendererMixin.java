package dev.ski.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.vertex.PoseStack;

import dev.ski.client.render.GearLayer;
import dev.ski.client.render.RiderPose;
import dev.ski.rider.RiderState;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.world.phys.Vec3;

/** Puts skis on players, leans them as they ski, and shows them at the height of the smoothed ground. */
@Mixin(PlayerRenderer.class)
public abstract class PlayerRendererMixin extends LivingEntityRenderer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
	private PlayerRendererMixin(EntityRendererProvider.Context context, PlayerModel<AbstractClientPlayer> model, float shadowRadius) {
		super(context, model, shadowRadius);
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void ski$addSkis(CallbackInfo ci) {
		addLayer(new GearLayer(this));
	}

	@Inject(method = "setupRotations(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;FFFF)V", at = @At("RETURN"))
	private void ski$lean(AbstractClientPlayer player, PoseStack pose, float bob, float yBodyRot, float partialTick, float scale, CallbackInfo ci) {
		if (RiderState.of(player).shown.amount(partialTick) > 0) {
			RiderPose.lean(pose, player, partialTick, RiderPose.middle(pose, player, partialTick, yBodyRot), yBodyRot);
		}
	}

	@ModifyReturnValue(method = "getRenderOffset(Lnet/minecraft/client/player/AbstractClientPlayer;F)Lnet/minecraft/world/phys/Vec3;", at = @At("RETURN"))
	private Vec3 ski$lift(Vec3 offset, AbstractClientPlayer player, float partialTick) {
		RiderState state = RiderState.of(player);
		float amount = state.shown.amount(partialTick);
		if (amount <= 0) {
			return offset;
		}
		// The stance has its own crouch, and the skis are a sixteenth thick.
		return new Vec3(offset.x, offset.y * (1 - amount) + state.shown.lift(player, partialTick) + amount / 16, offset.z);
	}
}
