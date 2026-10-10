package dev.ski.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.ski.SkisItem;
import dev.ski.client.*;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.*;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The same customized board in the inventory, hands, item frames, and dropped items. */
@Mixin(ItemRenderer.class)
public abstract class BoardItemRendererMixin {
    @Inject(
            method =
                    "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void ski$customBoard(
            ItemStack stack,
            ItemDisplayContext context,
            boolean left,
            PoseStack pose,
            MultiBufferSource buffers,
            int light,
            int overlay,
            BakedModel model,
            CallbackInfo ci) {
        if (!(stack.getItem() instanceof SkisItem) || !BoardTextures.custom(stack)) return;
        pose.pushPose();
        if (context == ItemDisplayContext.GUI) {
            pose.mulPose(Axis.XP.rotationDegrees(65));
            pose.mulPose(Axis.ZP.rotationDegrees(-32));
            pose.scale(0.47F, 0.47F, 0.47F);
        } else if (context == ItemDisplayContext.FIXED) {
            pose.mulPose(Axis.XP.rotationDegrees(90));
            pose.scale(0.48F, 0.48F, 0.48F);
        } else {
            model.getTransforms().getTransform(context).apply(left, pose);
            pose.mulPose(Axis.XP.rotationDegrees(70));
            pose.scale(0.5F, 0.5F, 0.5F);
        }
        pose.scale(1, -1, 1);
        WorkshopRenderer.renderBoard(stack, pose, buffers, light, false);
        pose.popPose();
        ci.cancel();
    }
}
