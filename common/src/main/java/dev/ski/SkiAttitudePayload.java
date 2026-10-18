package dev.ski;

import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * The complete body-to-world attitude, relayed by the server for other players and replay recordings, and
 * whether it is that of a board ridden switch: see {@link SkiState#chest}; and what they have hold of in the air,
 * as {@link SkiGrab#code} has it.
 */
public record SkiAttitudePayload(int skier, float x, float y, float z, float w, boolean switched, int grab) implements CustomPacketPayload {
	// A new ID prevents old two-angle packets from being decoded as quaternions.
	public static final Type<SkiAttitudePayload> TYPE = new Type<>(Ski.id("attitude"));
	// Recordings made before there were boards end with the rotation, and are of nobody who rode one switch;
	// those made before there were grabs end there, and are of nobody who had hold of anything.
	public static final StreamCodec<ByteBuf, SkiAttitudePayload> CODEC = StreamCodec.of((buffer, told) -> {
		VarInt.write(buffer, told.skier);
		buffer.writeFloat(told.x).writeFloat(told.y).writeFloat(told.z).writeFloat(told.w).writeBoolean(told.switched).writeByte(told.grab);
	}, buffer -> new SkiAttitudePayload(VarInt.read(buffer), buffer.readFloat(), buffer.readFloat(), buffer.readFloat(), buffer.readFloat(),
			buffer.isReadable() && buffer.readBoolean(), buffer.isReadable() ? buffer.readUnsignedByte() : 0));

	public SkiAttitudePayload(int skier, float x, float y, float z, float w, boolean switched) {
		this(skier, x, y, z, w, switched, 0);
	}

	public SkiAttitudePayload(int skier, Quaternionfc attitude, boolean switched, @Nullable SkiGrab grab) {
		this(skier, attitude.x(), attitude.y(), attitude.z(), attitude.w(), switched, SkiGrab.code(grab));
	}

	public SkiAttitudePayload(int skier, Quaternionfc attitude, boolean switched) {
		this(skier, attitude, switched, null);
	}

	public SkiAttitudePayload(int skier, Quaternionfc attitude) {
		this(skier, attitude, false);
	}

	public Quaternionf rotation() {
		return SkiAttitude.normalized(x, y, z, w);
	}

	/** Only the sender's own attitude may be relayed; players without skis have an upright body. */
	public SkiAttitudePayload from(Player player) {
		boolean worn = SkisItem.wornBy(player);
		return new SkiAttitudePayload(player.getId(), worn ? rotation() : SkiAttitude.upright(player.getYRot()), worn && switched, worn ? SkiGrab.of(grab) : null);
	}

	/** The local player predicts their own attitude and ignores echoes. */
	public void seen(Level level) {
		if (level.getEntity(skier) instanceof Player player && !player.isLocalPlayer()) {
			SkiState.of(player).acceptAttitude(rotation(), switched, SkiGrab.of(grab));
		}
	}

	@Override
	public Type<SkiAttitudePayload> type() {
		return TYPE;
	}
}
