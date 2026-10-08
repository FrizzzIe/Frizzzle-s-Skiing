package dev.ski;

import org.joml.Quaternionf;
import org.joml.Quaternionfc;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/** The complete body-to-world attitude, relayed by the server for other players and replay recordings. */
public record SkiAttitudePayload(int skier, float x, float y, float z, float w) implements CustomPacketPayload {
	// A new ID prevents old two-angle packets from being decoded as quaternions.
	public static final Type<SkiAttitudePayload> TYPE = new Type<>(Ski.id("attitude"));
	public static final StreamCodec<ByteBuf, SkiAttitudePayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, SkiAttitudePayload::skier,
			ByteBufCodecs.FLOAT, SkiAttitudePayload::x, ByteBufCodecs.FLOAT, SkiAttitudePayload::y,
			ByteBufCodecs.FLOAT, SkiAttitudePayload::z, ByteBufCodecs.FLOAT, SkiAttitudePayload::w, SkiAttitudePayload::new);

	public SkiAttitudePayload(int skier, Quaternionfc attitude) {
		this(skier, attitude.x(), attitude.y(), attitude.z(), attitude.w());
	}

	public Quaternionf rotation() {
		return SkiAttitude.normalized(x, y, z, w);
	}

	/** Only the sender's own attitude may be relayed; players without skis have an upright body. */
	public SkiAttitudePayload from(Player player) {
		return new SkiAttitudePayload(player.getId(), SkisItem.wornBy(player) ? rotation() : SkiAttitude.upright(player.getYRot()));
	}

	/** The local player predicts their own attitude and ignores echoes. */
	public void seen(Level level) {
		if (level.getEntity(skier) instanceof Player player && !player.isLocalPlayer()) {
			SkiState.of(player).acceptAttitude(rotation());
		}
	}

	@Override
	public Type<SkiAttitudePayload> type() {
		return TYPE;
	}
}
