package dev.ski.network;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import dev.ski.Ski;
import dev.ski.core.route.Route;
import dev.ski.rider.RiderState;
import dev.ski.route.Planner;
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
 * none yet. It answers with a {@link WayPayload}.
 *
 * @param reach  how far around the player the way may go, in blocks, if it is only to go down
 * @param speed  the speed that the player has, as {@link RiderState#speed}
 * @param gentle how much the way may drop for each block along before that is held against it
 * @param there  whether it is to go to a place
 * @param x      where that is; and so {@code z}
 */
public record WayAskPayload(int reach, float speed, float gentle, boolean there, double x, double z) implements CustomPacketPayload {
	public static final Type<WayAskPayload> TYPE = new Type<>(Ski.id("ask"));
	public static final StreamCodec<ByteBuf, WayAskPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, WayAskPayload::reach, ByteBufCodecs.FLOAT, WayAskPayload::speed, ByteBufCodecs.FLOAT, WayAskPayload::gentle,
			ByteBufCodecs.BOOL, WayAskPayload::there, ByteBufCodecs.DOUBLE, WayAskPayload::x, ByteBufCodecs.DOUBLE, WayAskPayload::z, WayAskPayload::new);

	/** A player is not answered again until this many ticks after they last asked, nor while they are being answered. */
	private static final int AGAIN = 40;
	/** No faster than this is anyone taken to be going. */
	private static final float FASTEST = 4;
	/** A way is planned to no further off than this, in blocks: to what is further, it is planned for this much of how far it is. */
	public static final double FURTHEST = Route.REACH_MOST;
	/** When each player last asked, as the tick of the server, and whether they are yet to be answered: the server's thread's alone. */
	private static final Map<ServerPlayer, int[]> ASKED = new WeakHashMap<>();

	/** What the player wants of the way, as far as it is to be had. */
	public Route.Wish wish(double fromX, double fromZ) {
		if (!there || !Double.isFinite(x) || !Double.isFinite(z)) {
			return Route.Wish.down(gentle);
		}
		double away = Math.hypot(x - fromX, z - fromZ), part = away > FURTHEST ? FURTHEST / away : 1;
		return Route.Wish.to(gentle, fromX + (x - fromX) * part, fromZ + (z - fromZ) * part);
	}

	/** Had by a server from a player, who is answered in a while with what the way is. */
	public void answer(ServerPlayer player, Consumer<WayPayload> reply) {
		answer(player, Route.Mode.BALANCED, reply);
	}

	void answer(ServerPlayer player, Route.Mode mode, Consumer<WayPayload> reply) {
		MinecraftServer server = player.server;
		int[] asked = ASKED.computeIfAbsent(player, whoever -> new int[] {server.getTickCount() - AGAIN, 0});
		if (asked[1] != 0 || server.getTickCount() - asked[0] < AGAIN) {
			return;
		}
		asked[0] = server.getTickCount();
		asked[1] = 1;
		Planner.plan(player.serverLevel(), player.getX(), player.getY(), player.getZ(), Float.isFinite(speed) ? Mth.clamp(speed, 0, FASTEST) : 0, reach, wish(player.getX(), player.getZ()).withMode(mode),
				task -> server.tell(new TickTask(server.getTickCount(), task))).thenAccept(route -> server.execute(() -> {
					asked[1] = 0;
					if (!player.hasDisconnected()) {
						reply.accept(WayPayload.of(route));
					}
				}));
	}

	@Override
	public Type<WayAskPayload> type() {
		return TYPE;
	}
}
