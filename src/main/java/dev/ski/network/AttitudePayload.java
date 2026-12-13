package dev.ski.network;

import dev.ski.Ski;
import dev.ski.rider.Attitude;
import dev.ski.rider.GearItem;
import dev.ski.rider.Grab;
import dev.ski.rider.RiderState;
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
 * whether it is that of a board ridden switch: see {@link RiderState#chest}; what they have hold of in the air,
 * as {@link Grab#code} has it; and any active crash phase packed into the upper 3 bits of the grab byte.
 */
public record AttitudePayload(int skier, float x, float y, float z, float w, boolean switched, int grab, int crash) implements CustomPacketPayload {
	// A new ID prevents old two-angle packets from being decoded as quaternions.
	public static final Type<AttitudePayload> TYPE = new Type<>(Ski.id("attitude"));
	// Recordings made before there were boards end with the rotation, and are of nobody who rode one switch;
	// those made before there were grabs end there, and are of nobody who had hold of anything.
	// Packing crash (3 bits) into the upper bits of the grab byte keeps crash=0 byte-for-byte identical.
	public static final StreamCodec<ByteBuf, AttitudePayload> CODEC = StreamCodec.of((buffer, told) -> {
		VarInt.write(buffer, told.skier);
		int packed = (told.grab & 0x1F) | ((told.crash & 0x07) << 5);
		buffer.writeFloat(told.x).writeFloat(told.y).writeFloat(told.z).writeFloat(told.w).writeBoolean(told.switched).writeByte(packed);
	}, buffer -> {
		int skier = VarInt.read(buffer);
		float x = buffer.readFloat(), y = buffer.readFloat(), z = buffer.readFloat(), w = buffer.readFloat();
		boolean switched = buffer.isReadable() && buffer.readBoolean();
		int packed = buffer.isReadable() ? buffer.readUnsignedByte() : 0;
		return new AttitudePayload(skier, x, y, z, w, switched, packed & 0x1F, (packed >> 5) & 0x07);
	});

	public AttitudePayload(int skier, float x, float y, float z, float w, boolean switched, int grab) {
		this(skier, x, y, z, w, switched, grab, 0);
	}

	public AttitudePayload(int skier, float x, float y, float z, float w, boolean switched) {
		this(skier, x, y, z, w, switched, 0, 0);
	}

	public AttitudePayload(int skier, Quaternionfc attitude, boolean switched, @Nullable Grab grab, int crash) {
		this(skier, attitude.x(), attitude.y(), attitude.z(), attitude.w(), switched, Grab.code(grab), crash);
	}

	public AttitudePayload(int skier, Quaternionfc attitude, boolean switched, @Nullable Grab grab) {
		this(skier, attitude, switched, grab, 0);
	}

	public AttitudePayload(int skier, Quaternionfc attitude, boolean switched) {
		this(skier, attitude, switched, null, 0);
	}

	public AttitudePayload(int skier, Quaternionfc attitude) {
		this(skier, attitude, false);
	}

	public Quaternionf rotation() {
		return Attitude.normalized(x, y, z, w);
	}

	/** Only the sender's own attitude may be relayed; players without skis have an upright body. */
	public AttitudePayload from(Player player) {
		boolean worn = GearItem.wornBy(player);
		return new AttitudePayload(player.getId(), worn ? rotation() : Attitude.upright(player.getYRot()), worn && switched,
				worn ? Grab.of(grab) : null, worn ? (crash & 0x07) : 0);
	}

	/** The local player predicts their own attitude and ignores echoes. */
	public void seen(Level level) {
		if (level.getEntity(skier) instanceof Player player && !player.isLocalPlayer()) {
			RiderState.of(player).acceptAttitude(rotation(), switched, Grab.of(grab), crash);
		}
	}

	@Override
	public Type<AttitudePayload> type() {
		return TYPE;
	}
}
