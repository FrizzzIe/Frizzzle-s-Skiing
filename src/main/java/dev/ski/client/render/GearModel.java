package dev.ski.client.render;

import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import dev.ski.Ski;
import dev.ski.rider.Gear;
import dev.ski.rider.GearItem;
import dev.ski.rider.RiderState;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * A ski, drawn under each foot of a player model, or where the feet would be when the player is not drawn; and a pole, for each hand.
 * Or one board, under both feet.
 */
public final class GearModel {
	public static final ResourceLocation TEXTURE = Ski.id("textures/entity/skis.png"), BOARD = Ski.id("textures/entity/snowboard.png");
	/** How far from the middle of a board each binding is: where the feet of one who stands astride it are. */
	static final float BINDING = 4.9F;

	private static ModelPart pole;
	private static final GearRenderPass renderPass = new GearRenderPass();
	private static final Object RIGHT_SKI_MOTION = new Object(), LEFT_SKI_MOTION = new Object(), BOARD_MOTION = new Object();

	private GearModel() {
	}

	/**
	 * One ski, its top where the sole of the foot is, with its binding near the middle and its tip in front. One pole, hanging from
	 * where the hand has it, with a grip above that and a basket short of the tip. One board, as a ski is but for both feet: wider
	 * and shorter, turned up at both ends, since it is ridden either end first, and with a binding for each foot across it.
	 */
	private static void create() {
		MeshDefinition mesh = new MeshDefinition();
		mesh.getRoot().addOrReplaceChild("pole", CubeListBuilder.create()
				.texOffs(24, 32).addBox(-0.5F, -2, -0.5F, 1, RiderPose.POLE + 2, 1, new CubeDeformation(-0.2F, 0, -0.2F))
				.texOffs(32, 32).addBox(-0.5F, -2, -0.5F, 1, 5, 1, new CubeDeformation(0.15F))
				.texOffs(40, 32).addBox(-1.5F, RiderPose.POLE - 3, -1.5F, 3, 1, 3, new CubeDeformation(0, -0.3F, 0)), PartPose.ZERO);
		ModelPart root = LayerDefinition.create(mesh, 64, 64).bakeRoot();
		pole = root.getChild("pole");
	}

	public static RenderType renderType() {
		return RenderType.entityCutoutNoCull(TEXTURE);
	}

	public static RenderType boardRenderType() {
		return RenderType.entityCutoutNoCull(BOARD);
	}

	/** Where the sole of the foot is of a leg that begins at a place and is turned as given: one swung forward stands on its front edge. */
	private static Vector3f foot(float hipX, float hipY, float hipZ, float xRot, float yRot, float zRot) {
		return new Vector3f(0, RiderPose.LEG, 0).rotate(new Quaternionf().rotationZYX(zRot, yRot, xRot)).add(hipX, hipY + RiderPose.HALF_FOOT * Math.abs(Mth.sin(xRot)), hipZ);
	}

	/** Starts the entity pass after any earlier shader shadow rendering. */
	public static void beginWorldRender() {
		BoardTextures.beginFrame();
		var camera = Minecraft.getInstance().getCameraEntity();
		renderPass.begin(camera == null ? -1 : camera.getId());
	}

	/** A body mod can draw the camera player's normal ski layer in first person. */
	public static void playerDrawn(AbstractClientPlayer player) {
		renderPass.playerDrawn(player.getId());
	}

	/**
	 * Draws the ski of a leg that begins at a place and is turned as given. The ski lies flat whatever the leg
	 * does, but for {@code yaw} and {@code pitch}.
	 */
	public static void render(PoseStack pose, VertexConsumer consumer, int light, float hipX, float hipY, float hipZ, float xRot, float yRot, float zRot,
			float yaw, float pitch) {
		render(pose, consumer, light, hipX, hipY, hipZ, xRot, yRot, zRot, yaw, pitch, false);
	}

	public static void render(PoseStack pose, VertexConsumer consumer, int light, float hipX, float hipY, float hipZ, float xRot, float yRot, float zRot,
			float yaw, float pitch, boolean custom) {
		Vector3f foot = foot(hipX, hipY, hipZ, xRot, yRot, zRot);
		pose.pushPose();
		pose.translate(foot.x / 16, foot.y / 16, foot.z / 16);
		pose.mulPose(Axis.YP.rotation(yaw));
		pose.mulPose(Axis.XP.rotation(pitch));
		boolean motion = NanoXessMotion.begin(hipX < 0 ? RIGHT_SKI_MOTION : LEFT_SKI_MOTION, pose);
		try {
			DeckMesh.SKI.render(pose, consumer, light, custom);
			BindingModel.SKI.render(pose, consumer, light);
		} finally {
			NanoXessMotion.end(motion);
			pose.popPose();
		}
	}

	/**
	 * Draws the board under two feet, midway between them, with its nose to the left one: which is the way
	 * that its rider goes, turned to the right of that as they are. It lies flat whatever the legs do, but for
	 * {@code pitch}, as a ski does.
	 */
	public static void renderBoard(PoseStack pose, VertexConsumer consumer, int light, Vector3f right, Vector3f left, float pitch) {
		renderBoard(pose, consumer, light, right, left, pitch, false);
	}

	public static void renderBoard(PoseStack pose, VertexConsumer consumer, int light, Vector3f right, Vector3f left, float pitch, boolean custom) {
		pose.pushPose();
		pose.translate((right.x + left.x) / 32, (right.y + left.y) / 32, (right.z + left.z) / 32);
		pose.mulPose(Axis.YP.rotation(-Mth.HALF_PI));
		pose.mulPose(Axis.XP.rotation(pitch));
		boolean motion = NanoXessMotion.begin(BOARD_MOTION, pose);
		try {
			DeckMesh.BOARD.render(pose, consumer, light, custom);
			BindingModel.renderBoard(pose, consumer, light);
		} finally {
			NanoXessMotion.end(motion);
			pose.popPose();
		}
	}

	/** Draws the board under the feet of two legs that begin at {@code hipX} to either side and are turned as given, the right one first. */
	public static void renderBoard(PoseStack pose, VertexConsumer consumer, int light, float hipX, float hipRight, float hipLeft, float hipZ, float kneeRight,
			float kneeLeft, float spread, float pitch) {
		renderBoard(pose, consumer, light, hipX, hipRight, hipLeft, hipZ, kneeRight, kneeLeft, spread, pitch, false);
	}

	public static void renderBoard(PoseStack pose, VertexConsumer consumer, int light, float hipX, float hipRight, float hipLeft, float hipZ, float kneeRight,
			float kneeLeft, float spread, float pitch, boolean custom) {
		renderBoard(pose, consumer, light, foot(hipX, hipRight, hipZ, -kneeRight, 0, spread), foot(-hipX, hipLeft, hipZ, -kneeLeft, 0, -spread), pitch, custom);
	}

	/** Draws the board under the feet of two legs of a model. */
	public static void renderBoard(PoseStack pose, VertexConsumer consumer, int light, ModelPart right, ModelPart left, float pitch) {
		renderBoard(pose, consumer, light, right, left, pitch, false);
	}

	public static void renderBoard(PoseStack pose, VertexConsumer consumer, int light, ModelPart right, ModelPart left, float pitch, boolean custom) {
		renderBoard(pose, consumer, light, foot(right.x, right.y, right.z, right.xRot, right.yRot, right.zRot),
				foot(left.x, left.y, left.z, left.xRot, left.yRot, left.zRot), pitch, custom);
	}

	public static void renderLooseBoard(PoseStack pose, VertexConsumer consumer, int light, boolean custom, boolean hideBindings) {
		DeckMesh.BOARD.render(pose, consumer, light, custom);
		if (!hideBindings) BindingModel.renderBoard(pose, consumer, light);
	}

	public static void renderLooseSki(PoseStack pose, VertexConsumer consumer, int light, boolean custom, boolean hideBindings) {
		DeckMesh.SKI.render(pose, consumer, light, custom);
		if (!hideBindings) BindingModel.SKI.render(pose, consumer, light);
	}

	/**
	 * Draws the pole in the hand of an arm that begins at a place and is turned as given. Which way the pole
	 * goes from there is not the arm's doing: back by {@code lean} from straight down, and to the side by {@code splay}.
	 *
	 * @param side 1 for the right arm, -1 for the left
	 */
	public static void renderPole(PoseStack pose, VertexConsumer consumer, int light, float shoulderX, float shoulderY, float shoulderZ, float xRot, float yRot,
			float zRot, int side, float lean, float splay) {
		if (pole == null) {
			create();
		}
		// An arm hangs a little to the outside of where it begins.
		Vector3f hand = new Vector3f(-side, RiderPose.HAND, 0).rotate(new Quaternionf().rotationZYX(zRot, yRot, xRot)).add(shoulderX, shoulderY, shoulderZ);
		pose.pushPose();
		pose.translate(hand.x / 16, hand.y / 16, hand.z / 16);
		pose.mulPose(Axis.XP.rotation(lean));
		pose.mulPose(Axis.ZP.rotation(splay));
		pole.render(pose, consumer, light, OverlayTexture.NO_OVERLAY);
		pose.popPose();
	}

	/**
	 * Draws the skis of the player whose eyes the camera is in, or their board. The game draws nothing of that
	 * player, and skis that are not there when looking down are a strange thing to stand on.
	 */
	public static void renderFirstPerson(Camera camera, float partialTick) {
		if (!renderPass.needsFirstPerson() || camera.isDetached() || !(camera.getEntity() instanceof AbstractClientPlayer player) || player.isSpectator() || player.isInvisible()
				|| player.isSleeping() || !GearItem.wornBy(player)) {
			return;
		}
		RiderState state = RiderState.of(player);
		RiderPose stance = RiderPose.of(player, partialTick);
		if (stance.amount() <= 0) {
			return;
		}
		Vec3 eye = camera.getPosition();
		PoseStack pose = new PoseStack();
		pose.translate(Mth.lerp(partialTick, player.xo, player.getX()) - eye.x,
				Mth.lerp(partialTick, player.yo, player.getY()) + state.shown.lift(player, partialTick) + stance.amount() / 16 - eye.y,
				Mth.lerp(partialTick, player.zo, player.getZ()) - eye.z);
		// As the player's own model is put in place.
		float scale = player.getScale() * 0.9375F;
		pose.mulPose(Axis.YP.rotationDegrees(180 - Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot)));
		RiderPose.lean(pose, player, partialTick);
		pose.scale(-scale, -scale, scale);
		pose.translate(0, -1.501F, 0);

		boolean motion = NanoXessMotion.beginFirstPerson(player, partialTick);
		try {
			renderFirstPersonGear(pose, player, partialTick, state, stance);
		} finally {
			NanoXessMotion.endFirstPerson(motion);
		}
	}

	private static void renderFirstPersonGear(PoseStack pose, AbstractClientPlayer player, float partialTick, RiderState state, RiderPose stance) {
		int light = LevelRenderer.getLightColor(player.level(), BlockPos.containing(player.getEyePosition(partialTick)));
		MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
		var stack = player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.FEET);
		boolean custom = BoardTextures.custom(stack);
		if (state.gear == Gear.BOARD) {
			RenderType type = BoardTextures.type(stack, 0);
			renderBoard(pose, buffers.getBuffer(type), light, RiderPose.HIP_X, stance.hipRight(), stance.hipLeft(), stance.hipZ(), stance.kneeRight(),
					stance.kneeLeft(), stance.spread(), stance.skiPitch(), custom);
			buffers.endBatch(type);
			return;
		}
		RenderType right = BoardTextures.type(stack, 0), left = BoardTextures.type(stack, 1);
		render(pose, buffers.getBuffer(right), light, RiderPose.HIP_X, stance.hipRight(), stance.hipZ(), -stance.kneeRight(), 0, stance.spread(), -stance.toeIn(), stance.skiPitch(), custom);
		render(pose, buffers.getBuffer(left), light, -RiderPose.HIP_X, stance.hipLeft(), stance.hipZ(), -stance.kneeLeft(), 0, -stance.spread(), stance.toeIn(), stance.skiPitch(), custom);
		buffers.endBatch(right);
		if (left != right) buffers.endBatch(left);
	}
}
