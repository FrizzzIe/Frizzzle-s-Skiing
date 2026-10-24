package dev.ski.network;

import dev.ski.Ski;
import dev.ski.route.Route;
import dev.ski.terrain.Terrain;
import org.jetbrains.annotations.Nullable;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * The way down that a server has planned for a player who sent a {@link WayAskPayload}: every few points of
 * it, which is enough to put the rest back between them, or none at all if there is no way worth the name.
 *
 * @param x       where each point is; and so {@code z}
 * @param ground  how high the ground is taken to be there
 * @param surface which {@link Terrain.Surface} it is taken to have
 */
public record WayPayload(double[] x, double[] z, float[] ground, byte[] surface) implements CustomPacketPayload {
	public static final Type<WayPayload> TYPE = new Type<>(Ski.id("way"));
	public static final StreamCodec<FriendlyByteBuf, WayPayload> CODEC = StreamCodec.ofMember(WayPayload::write, WayPayload::new);

	/** One point in this many is sent, and no more than this many are taken. */
	private static final int EVERY = 4, MOST = 1 << 15;

	private WayPayload(int size) {
		this(new double[size], new double[size], new float[size], new byte[size]);
	}

	private WayPayload(FriendlyByteBuf buffer) {
		this(Math.min(buffer.readVarInt(), MOST));
		for (int i = 0; i < x.length; i++) {
			// From the first, which is no nearer to the middle of the world than a float has room for.
			x[i] = i == 0 ? buffer.readDouble() : x[0] + buffer.readFloat();
			z[i] = i == 0 ? buffer.readDouble() : z[0] + buffer.readFloat();
			ground[i] = buffer.readFloat();
			surface[i] = (byte) Math.floorMod(buffer.readByte(), Terrain.Surface.values().length);
		}
	}

	private void write(FriendlyByteBuf buffer) {
		buffer.writeVarInt(x.length);
		for (int i = 0; i < x.length; i++) {
			if (i == 0) {
				buffer.writeDouble(x[0]).writeDouble(z[0]);
			} else {
				buffer.writeFloat((float) (x[i] - x[0])).writeFloat((float) (z[i] - z[0]));
			}
			buffer.writeFloat(ground[i]).writeByte(surface[i]);
		}
	}

	/** What is sent of a way, or of there being none. */
	public static WayPayload of(@Nullable Route route) {
		if (route == null) {
			return new WayPayload(0);
		}
		WayPayload way = new WayPayload(Math.min(MOST, (route.size + EVERY - 2) / EVERY + 1));
		for (int i = 0; i < way.x.length; i++) {
			int point = Math.min(route.size - 1, i * EVERY);
			way.x[i] = route.x[point];
			way.z[i] = route.z[point];
			way.ground[i] = route.ground[point];
			way.surface[i] = route.surface[point];
		}
		return way;
	}

	/** The way that was sent, with the points that were left out put back, or null if there is none. */
	@Nullable
	public Route route() {
		return Route.of(x, z, ground, surface);
	}

	@Override
	public Type<WayPayload> type() {
		return TYPE;
	}
}
