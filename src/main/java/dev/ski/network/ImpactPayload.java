package dev.ski.network;

import dev.ski.Ski;
import dev.ski.compat.microvoxel.DeepSnow;
import dev.ski.core.rider.Forces;
import dev.ski.core.rider.Penalties;
import dev.ski.core.terrain.Surface;
import dev.ski.rider.GearItem;
import dev.ski.rider.RiderState;
import dev.ski.terrain.Terrain;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/**
 * Client-reported landing or obstacle-collision event, validated and authoritatively evaluated on the server
 * against the server's surface/snow state and observed velocity bounds.
 */
public record ImpactPayload(byte kind, float normalSpeed, float tiltDeg, byte grade, byte flags, float dirX, float dirZ)
		implements CustomPacketPayload {
	public static final Type<ImpactPayload> TYPE = new Type<>(Ski.id("impact"));
	public static final StreamCodec<ByteBuf, ImpactPayload> CODEC = StreamCodec.of((buffer, payload) -> {
		buffer.writeByte(payload.kind)
				.writeFloat(payload.normalSpeed)
				.writeFloat(payload.tiltDeg)
				.writeByte(payload.grade)
				.writeByte(payload.flags)
				.writeFloat(payload.dirX)
				.writeFloat(payload.dirZ);
	}, buffer -> new ImpactPayload(
			buffer.readByte(),
			buffer.readFloat(),
			buffer.readFloat(),
			buffer.readByte(),
			buffer.readByte(),
			buffer.readFloat(),
			buffer.readFloat()));

	public ImpactPayload(RiderState.PendingImpact pending) {
		this(pending.kind(), pending.normalSpeed(), pending.tiltDeg(), pending.grade(), pending.flags(), pending.dirX(), pending.dirZ());
	}

	public void apply(ServerPlayer player) {
		if (!player.isAlive() || player.isCreative() || player.isSpectator() || !GearItem.wornBy(player)) {
			return;
		}
		if (!Float.isFinite(normalSpeed) || !Float.isFinite(tiltDeg) || !Float.isFinite(dirX) || !Float.isFinite(dirZ)) {
			return;
		}
		RiderState state = RiderState.of(player);
		if (kind == RiderState.PendingImpact.KIND_LANDING) {
			if (!state.canAcceptLandingImpact(player.tickCount)) {
				return;
			}
			double obsDown = state.maxObservedDownSpeed();
			double fallEq = Math.sqrt(2.0 * Forces.GRAVITY * Math.max(0.0, Math.max(player.fallDistance, state.recentFallDistance())));
			double maxAllowed = Math.min(3.0, Math.max(obsDown, fallEq) * 1.35 + 0.35);
			double clampedSpeed = Mth.clamp(normalSpeed, 0.0, maxAllowed);
			Surface surface = Terrain.surface(player);
			double fresh = DeepSnow.fresh(player.level(), player.getX(), player.getY(), player.getZ());
			int snowKind = DeepSnow.kind(player.level(), player.getX(), player.getY(), player.getZ());
			Penalties.SurfaceProfile profile = Penalties.surfaceProfile(surface, fresh, snowKind, state.broken);
			Penalties.Grade[] grades = Penalties.Grade.values();
			Penalties.Grade parsedGrade = grade >= 0 && grade < grades.length ? grades[grade] : Penalties.Grade.CLEAN;
			float clampedTilt = Mth.clamp(tiltDeg, 0F, 180F);
			boolean headFirst = (flags & RiderState.PendingImpact.FLAG_HEAD_FIRST) != 0 || clampedTilt > Penalties.HEAD_FIRST_TILT;
			if (clampedSpeed > Penalties.CRASH_INTO * profile.impactForgive() || clampedTilt > Penalties.UPRIGHT_LIMIT + profile.tiltBonus()) {
				parsedGrade = Penalties.Grade.CRASH;
			}
			float damage = Penalties.landingDamage(clampedSpeed, parsedGrade, headFirst, profile);
			state.markFallHandled(player.tickCount);
			player.resetFallDistance();
			if (damage > 0F) {
				player.hurt(player.damageSources().fall(), damage);
			}
		} else if (kind == RiderState.PendingImpact.KIND_WALL) {
			if (!state.canAcceptWallImpact(player.tickCount)) {
				return;
			}
			double maxAllowed = Math.min(2.5, Math.max(state.maxObservedHorizSpeed(), 0.2) * 1.4 + 0.25);
			double clampedSpeed = Mth.clamp(normalSpeed, 0.0, maxAllowed);
			double len = Math.hypot(dirX, dirZ);
			Surface wallSurface = Surface.NONE;
			if (len > 1.0E-4) {
				double nx = dirX / len, nz = dirZ / len;
				BlockPos wallPos = BlockPos.containing(player.getX() + nx * 0.55, player.getY() + 0.9, player.getZ() + nz * 0.55);
				wallSurface = Terrain.surface(player.level().getBlockState(wallPos));
			}
			Penalties.WallEval eval = Penalties.evaluateWall(clampedSpeed, Penalties.wallHardness(wallSurface));
			if (eval.damage() > 0F) {
				player.hurt(player.damageSources().flyIntoWall(), eval.damage());
			}
		}
	}

	@Override
	public Type<ImpactPayload> type() {
		return TYPE;
	}
}
