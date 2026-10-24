package dev.ski.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.ski.rider.RiderState;
import dev.ski.terrain.Terrain;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Water and lava are in the way of a skier who goes fast enough to ride on them, as ground would be: of
 * whatever block they are in, weeds and all, and up to as high as they stand in it. That keeps the skier out
 * of them, and so they are neither wet nor burnt, nor is anything else done to them that is done to what is
 * in water. Only the player of this client is held up so, since nobody else is moved here: a server that had
 * water in its own player's way would have them run into it, where the client says that they went over it.
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateBaseMixin {
	@Shadow
	public abstract FluidState getFluidState();

	@ModifyReturnValue(method = "getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
			at = @At("RETURN"))
	private VoxelShape ski$holdSkimmer(VoxelShape shape, BlockGetter level, BlockPos pos, CollisionContext context) {
		if (context instanceof EntityCollisionContext of && of.getEntity() instanceof Player player && player.isLocalPlayer() && RiderState.of(player).floats) {
			FluidState fluid = getFluidState();
			if (!fluid.isEmpty()) {
				return Terrain.filled(shape, fluid.getHeight(level, pos), pos, player.getBoundingBox());
			}
		}
		return shape;
	}
}
