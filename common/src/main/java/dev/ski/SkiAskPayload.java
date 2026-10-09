package dev.ski;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/**
 * Sent by a client whose player wants a way that goes further than the client can see, down or to a place:
 * the server has the country that is there beyond that, and what the world is made out of where there is
 * none yet. It answers with a {@link SkiWayPayload}.
 *
 * @param reach  how far around the player the way may go, in blocks, if it is only to go down
 * @param speed  the speed that the player has, as {@link SkiState#speed}
 * @param gentle how much the way may drop for each block along before that is held against it
 * @param there  whether it is to go to a place
 * @param x      where that is; and so {@code z}
 */
public record SkiAskPayload(int reach, float speed, float gentle, boolean there, double x, double z) implements CustomPacketPayload {
	public static final Type<SkiAskPayload> TYPE = new Type<>(Ski.id("ask"));
	public static final StreamCodec<ByteBuf, SkiAskPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, SkiAskPayload::reach, ByteBufCodecs.FLOAT, SkiAskPayload::speed, ByteBufCodecs.FLOAT, SkiAskPayload::gentle,
			ByteBufCodecs.BOOL, SkiAskPayload::there, ByteBufCodecs.DOUBLE, SkiAskPayload::x, ByteBufCodecs.DOUBLE, SkiAskPayload::z, SkiAskPayload::new);

	/** A player is not answered again until this many ticks after they last asked, nor while they are being answered. */
	private static final int AGAIN = 40;
	/** No faster than this is anyone taken to be going. */
	private static final float FASTEST = 4;
	/** A way is planned to no further off than this, in blocks: to what is further, it is planned for this much of how far it is. */
	public static final double FURTHEST = SkiRoute.REACH_MOST;
	/** When each player last asked, as the tick of the server, and whether they are yet to be answered: the server's thread's alone. */
	private static final Map<ServerPlayer, int[]> ASKED = new WeakHashMap<>();

	/** What the player wants of the way, as far as it is to be had. */
	public SkiRoute.Wish wish(double fromX, double fromZ) {
		if (!there || !Double.isFinite(x) || !Double.isFinite(z)) {
			return SkiRoute.Wish.down(gentle);
		}
		double away = Math.hypot(x - fromX, z - fromZ), part = away > FURTHEST ? FURTHEST / away : 1;
		return SkiRoute.Wish.to(gentle, fromX + (x - fromX) * part, fromZ + (z - fromZ) * part);
	}

	/** Had by a server from a player, who is answered in a while with what the way is. */
	public void answer(ServerPlayer player, Consumer<SkiWayPayload> reply) {
		answer(player, SkiRoute.Mode.BALANCED, reply);
	}

	void answer(ServerPlayer player, SkiRoute.Mode mode, Consumer<SkiWayPayload> reply) {
		MinecraftServer server = player.server;
		int[] asked = ASKED.computeIfAbsent(player, whoever -> new int[] {server.getTickCount() - AGAIN, 0});
		if (asked[1] != 0 || server.getTickCount() - asked[0] < AGAIN) {
			return;
		}
		asked[0] = server.getTickCount();
		asked[1] = 1;
		SkiRoute.plan(player.serverLevel(), player.getX(), player.getY(), player.getZ(), Float.isFinite(speed) ? Mth.clamp(speed, 0, FASTEST) : 0, reach, wish(player.getX(), player.getZ()).withMode(mode),
				task -> server.tell(new TickTask(server.getTickCount(), task))).thenAccept(route -> server.execute(() -> {
					asked[1] = 0;
					if (!player.hasDisconnected()) {
						reply.accept(SkiWayPayload.of(route));
					}
				}));
	}

	@Override
	public Type<SkiAskPayload> type() {
		return TYPE;
	}
}
