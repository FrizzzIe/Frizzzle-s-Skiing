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
 * Sent by a client whose player wants a way down that goes further than the client can see: the server has
 * the country that is there beyond that, and what the world is made out of where there is none yet. It
 * answers with a {@link SkiWayPayload}.
 *
 * @param reach how far around the player the way may go, in blocks
 * @param speed the speed that the player has, as {@link SkiState#speed}
 */
public record SkiAskPayload(int reach, float speed) implements CustomPacketPayload {
	public static final Type<SkiAskPayload> TYPE = new Type<>(Ski.id("ask"));
	public static final StreamCodec<ByteBuf, SkiAskPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, SkiAskPayload::reach, ByteBufCodecs.FLOAT, SkiAskPayload::speed, SkiAskPayload::new);

	/** A player is not answered again until this many ticks after they last asked, nor while they are being answered. */
	private static final int AGAIN = 40;
	/** No faster than this is anyone taken to be going. */
	private static final float FASTEST = 4;
	/** When each player last asked, as the tick of the server, and whether they are yet to be answered: the server's thread's alone. */
	private static final Map<ServerPlayer, int[]> ASKED = new WeakHashMap<>();

	/** Had by a server from a player, who is answered in a while with what the way is. */
	public void answer(ServerPlayer player, Consumer<SkiWayPayload> reply) {
		MinecraftServer server = player.server;
		int[] asked = ASKED.computeIfAbsent(player, whoever -> new int[] {server.getTickCount() - AGAIN, 0});
		if (asked[1] != 0 || server.getTickCount() - asked[0] < AGAIN) {
			return;
		}
		asked[0] = server.getTickCount();
		asked[1] = 1;
		SkiRoute.plan(player.serverLevel(), player.getX(), player.getY(), player.getZ(), Float.isFinite(speed) ? Mth.clamp(speed, 0, FASTEST) : 0, reach,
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
