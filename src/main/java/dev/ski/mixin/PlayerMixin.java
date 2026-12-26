package dev.ski.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import dev.ski.rider.Physics;
import dev.ski.rider.RiderHolder;
import dev.ski.rider.RiderState;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Gives every player a skiing state, and hands their movement to the skis while they are on them. */
@Mixin(Player.class)
public abstract class PlayerMixin extends LivingEntity implements RiderHolder {
	@Unique
	private RiderState ski$state;

	private PlayerMixin(EntityType<? extends LivingEntity> type, Level level) {
		super(type, level);
	}

	@Override
	public RiderState ski$state() {
		if (ski$state == null) {
			ski$state = new RiderState(this.level().isClientSide);
		}
		return ski$state;
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void ski$tick(CallbackInfo ci) {
		ski$state().tick((Player) (Object) this);
	}

	@Inject(method = "travel", at = @At("HEAD"), cancellable = true)
	private void ski$travel(Vec3 input, CallbackInfo ci) {
		if (Physics.travel((Player) (Object) this, input, jumping)) {
			ci.cancel();
		}
	}

	/** A jump on skis is the skis' to make, and is not made by the key going down. */
	@Inject(method = "jumpFromGround", at = @At("HEAD"), cancellable = true)
	private void ski$noHop(CallbackInfo ci) {
		if (Physics.moves((Player) (Object) this)) {
			ci.cancel();
		}
	}

	@ModifyVariable(method = "causeFallDamage", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private float ski$landOnSlope(float distance) {
		return ski$state().fallDistance((Player) (Object) this, distance);
	}

	@Inject(method = "playStepSound", at = @At("HEAD"), cancellable = true)
	private void ski$noSteps(CallbackInfo ci) {
		if (ski$state().skiing) {
			ci.cancel();
		}
	}

	/** Crouching on skis is a tuck, not a way to keep off an edge. */
	@ModifyReturnValue(method = "isStayingOnGroundSurface", at = @At("RETURN"))
	private boolean ski$goOverEdges(boolean staying) {
		return staying && !ski$state().skiing;
	}
}
