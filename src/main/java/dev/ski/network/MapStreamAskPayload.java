package dev.ski.network;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import dev.ski.Ski;
import dev.ski.map.MapSurvey;
import org.jetbrains.annotations.Nullable;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;

/** Optional streaming protocol; a null area cancels this request. */
public record MapStreamAskPayload(int request, @Nullable MapAskPayload area) implements CustomPacketPayload {
	public static final Type<MapStreamAskPayload> TYPE = new Type<>(Ski.id("map_stream_ask"));
	public static final StreamCodec<FriendlyByteBuf, MapStreamAskPayload> CODEC = StreamCodec.ofMember(MapStreamAskPayload::write, MapStreamAskPayload::read);
	private static final Map<ServerPlayer, State> ASKED = new WeakHashMap<>();
	private static final class State {
		int tick, request;
		AtomicBoolean cancelled = new AtomicBoolean();
		State(int tick) { this.tick = tick; }
	}
	public MapStreamAskPayload {
		if (request <= 0) throw new IllegalArgumentException("Invalid map request");
	}
	private static MapStreamAskPayload read(FriendlyByteBuf buffer) {
		int request = buffer.readVarInt();
		return new MapStreamAskPayload(request, buffer.readBoolean() ? MapAskPayload.CODEC.decode(buffer) : null);
	}
	private void write(FriendlyByteBuf buffer) {
		buffer.writeVarInt(request).writeBoolean(area != null);
		if (area != null) MapAskPayload.CODEC.encode(buffer, area);
	}
	/** Invoked only on the server thread. An obsolete worker can never send into a new request. */
	public void answer(ServerPlayer player, Consumer<MapPartPayload> reply) {
		var server = player.server;
		State state = ASKED.computeIfAbsent(player, ignored -> new State(server.getTickCount() - MapAskPayload.AGAIN));
		if (area == null) {
			if (state.request == request) state.cancelled.set(true);
			return;
		}
		if (server.getTickCount() - state.tick < MapAskPayload.AGAIN
				|| Math.abs((double) area.x() - player.getX()) > MapAskPayload.FURTHEST
				|| Math.abs((double) area.z() - player.getZ()) > MapAskPayload.FURTHEST) return;
		state.cancelled.set(true);
		state.tick = server.getTickCount();
		state.request = request;
		AtomicBoolean cancelled = state.cancelled = new AtomicBoolean();
		var level = player.serverLevel();
		MapSurvey.make(level, area, task -> server.tell(new TickTask(server.getTickCount(), task)),
				patch -> reply.accept(new MapPartPayload(request, patch)),
				() -> cancelled.get() || player.hasDisconnected() || player.serverLevel() != level,
				player.getBlockX(), player.getBlockZ())
				.whenComplete((map, failure) -> server.execute(() -> {
					if (cancelled.get() || player.hasDisconnected() || player.serverLevel() != level) return;
					if (failure != null) Ski.LOGGER.error("Streaming map could not be made", failure);
					reply.accept(new MapPartPayload(request, null));
				}));
	}
	@Override public Type<MapStreamAskPayload> type() { return TYPE; }
}
