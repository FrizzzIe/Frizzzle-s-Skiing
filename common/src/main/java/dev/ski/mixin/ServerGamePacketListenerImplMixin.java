package dev.ski.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

import dev.ski.rider.RiderState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/**
 * The server checks a player's movement by making the same move in one go and seeing where that ends. A skier
 * goes over the blocks in several strides a tick, up steps and down them, and does not always end there. What
 * the server still refuses is a move that ends inside a block.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
	@Shadow
	public ServerPlayer player;

	@ModifyConstant(method = "handleMovePlayer", constant = @Constant(doubleValue = 0.0625), require = 0)
	private double ski$allowSkiing(double tolerance) {
		return RiderState.of(player).skiing ? Double.MAX_VALUE : tolerance;
	}
}
