package dev.ski.client;

import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import dev.ski.Ski;
import dev.ski.SkiState;
import dev.ski.SkisItem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** A ski, drawn under each foot of a player model, or where the feet would be when the player is not drawn. */
public final class SkiModel {
	public static final ResourceLocation TEXTURE = Ski.id("textures/entity/skis.png");

	private static ModelPart ski;

	private SkiModel() {
	}

	/** One ski, its top where the sole of the foot is and most of its length in front. */
	private static ModelPart create() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition ski = mesh.getRoot().addOrReplaceChild("ski", CubeListBuilder.create()
				.texOffs(0, 0).addBox(-1.5F, 0, -17, 3, 1, 26)
				.texOffs(0, 40).addBox(-2, -1, -3, 4, 1, 6, new CubeDeformation(0.25F, 0, 0)), PartPose.ZERO);
		ski.addOrReplaceChild("tip", CubeListBuilder.create().texOffs(0, 32).addBox(-1.5F, 0, -4, 3, 1, 4),
				PartPose.offsetAndRotation(0, 0, -17, -0.5F, 0, 0));
		return LayerDefinition.create(mesh, 64, 64).bakeRoot().getChild("ski");
	}

	public static RenderType renderType() {
		return RenderType.entityCutoutNoCull(TEXTURE);
	}

	/**
	 * Draws the ski of a leg that begins at a place and is turned as given. The ski lies flat whatever the leg
	 * does, but for {@code yaw} and {@code pitch}.
	 */
	public static void render(PoseStack pose, VertexConsumer consumer, int light, float hipX, float hipY, float hipZ, float xRot, float yRot, float zRot,
			float yaw, float pitch) {
		if (ski == null) {
			ski = create();
		}
		Vector3f foot = new Vector3f(0, SkiPose.LEG, 0).rotate(new Quaternionf().rotationZYX(zRot, yRot, xRot)).add(hipX, hipY, hipZ);
		pose.pushPose();
		// A leg swung forward stands on its front edge.
		pose.translate(foot.x / 16, (foot.y + SkiPose.HALF_FOOT * Math.abs(Mth.sin(xRot))) / 16, foot.z / 16);
		pose.mulPose(Axis.YP.rotation(yaw));
		pose.mulPose(Axis.XP.rotation(pitch));
		ski.render(pose, consumer, light, OverlayTexture.NO_OVERLAY);
		pose.popPose();
	}

	/**
	 * Draws the skis of the player whose eyes the camera is in. The game draws nothing of that player, and
	 * skis that are not there when looking down are a strange thing to stand on.
	 */
	public static void renderFirstPerson(Camera camera, float partialTick) {
		if (camera.isDetached() || !(camera.getEntity() instanceof AbstractClientPlayer player) || player.isSpectator() || player.isInvisible()
				|| player.isSleeping() || !SkisItem.wornBy(player)) {
			return;
		}
		SkiState state = SkiState.of(player);
		SkiPose stance = SkiPose.of(player, partialTick);
		if (stance.amount() <= 0) {
			return;
		}
		Vec3 eye = camera.getPosition();
		PoseStack pose = new PoseStack();
		pose.translate(Mth.lerp(partialTick, player.xo, player.getX()) - eye.x,
				Mth.lerp(partialTick, player.yo, player.getY()) + state.lift(player, partialTick) + stance.amount() / 16 - eye.y,
				Mth.lerp(partialTick, player.zo, player.getZ()) - eye.z);
		// As the player's own model is put in place.
		float scale = player.getScale() * 0.9375F;
		pose.mulPose(Axis.YP.rotationDegrees(180 - Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot)));
		SkiPose.lean(pose, player, partialTick);
		pose.scale(-scale, -scale, scale);
		pose.translate(0, -1.501F, 0);

		int light = LevelRenderer.getLightColor(player.level(), BlockPos.containing(player.getEyePosition(partialTick)));
		MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
		VertexConsumer consumer = buffers.getBuffer(renderType());
		render(pose, consumer, light, SkiPose.HIP_X, stance.hipY(), stance.hipZ(), -stance.knee(), 0, stance.spread(), -stance.toeIn(), stance.skiPitch());
		render(pose, consumer, light, -SkiPose.HIP_X, stance.hipY(), stance.hipZ(), -stance.knee(), 0, -stance.spread(), stance.toeIn(), stance.skiPitch());
		buffers.endBatch(renderType());
	}
}
