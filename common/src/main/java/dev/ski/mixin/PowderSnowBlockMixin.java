package dev.ski.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.ski.rider.GearItem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Skis keep their wearer on top of powder snow, as leather boots do, and more: boots let through whoever
 * falls on to it, sneaks on it or walks into the side of it, and a skier does all three all the time. To one
 * on skis it is a block like any other, unless they are in it already and have to get out.
 */
@Mixin(PowderSnowBlock.class)
public abstract class PowderSnowBlockMixin {
	@ModifyReturnValue(method = "canEntityWalkOnPowderSnow", at = @At("RETURN"))
	private static boolean ski$floatOnPowder(boolean walks, Entity entity) {
		return walks || entity instanceof Player player && GearItem.wornBy(player);
	}

	@ModifyReturnValue(method = "getCollisionShape", at = @At("RETURN"))
	private VoxelShape ski$holdSkier(VoxelShape shape, BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		if (context instanceof EntityCollisionContext of && of.getEntity() instanceof Player player && GearItem.wornBy(player)
				&& !player.getBoundingBox().intersects(pos.getX() + 0.001, pos.getY() + 0.001, pos.getZ() + 0.001, pos.getX() + 0.999, pos.getY() + 0.999, pos.getZ() + 0.999)) {
			return Shapes.block();
		}
		return shape;
	}
}
