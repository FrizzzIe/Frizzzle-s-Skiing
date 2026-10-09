package dev.ski;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.jetbrains.annotations.Nullable;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;

/** Optional streaming protocol; a null area cancels this request. */
public record SkiMapStreamAskPayload(int request, @Nullable SkiMapAskPayload area) implements CustomPacketPayload {
	public static final Type<SkiMapStreamAskPayload> TYPE = new Type<>(Ski.id("map_stream_ask"));
	public static final StreamCodec<FriendlyByteBuf, SkiMapStreamAskPayload> CODEC = StreamCodec.ofMember(SkiMapStreamAskPayload::write, SkiMapStreamAskPayload::read);
	private static final Map<ServerPlayer, State> ASKED = new WeakHashMap<>();
	private static final class State {
		int tick, request;
		AtomicBoolean cancelled = new AtomicBoolean();
		State(int tick) { this.tick = tick; }
	}
	public SkiMapStreamAskPayload {
		if (request <= 0) throw new IllegalArgumentException("Invalid map request");
	}
	private static SkiMapStreamAskPayload read(FriendlyByteBuf buffer) {
		int request = buffer.readVarInt();
		return new SkiMapStreamAskPayload(request, buffer.readBoolean() ? SkiMapAskPayload.CODEC.decode(buffer) : null);
	}
	private void write(FriendlyByteBuf buffer) {
		buffer.writeVarInt(request).writeBoolean(area != null);
		if (area != null) SkiMapAskPayload.CODEC.encode(buffer, area);
	}
	/** Invoked only on the server thread. An obsolete worker can never send into a new request. */
	public void answer(ServerPlayer player, Consumer<SkiMapPartPayload> reply) {
		var server = player.server;
		State state = ASKED.computeIfAbsent(player, ignored -> new State(server.getTickCount() - SkiMapAskPayload.AGAIN));
		if (area == null) {
			if (state.request == request) state.cancelled.set(true);
			return;
		}
		if (server.getTickCount() - state.tick < SkiMapAskPayload.AGAIN
				|| Math.abs((double) area.x() - player.getX()) > SkiMapAskPayload.FURTHEST
				|| Math.abs((double) area.z() - player.getZ()) > SkiMapAskPayload.FURTHEST) return;
		state.cancelled.set(true);
		state.tick = server.getTickCount();
		state.request = request;
		AtomicBoolean cancelled = state.cancelled = new AtomicBoolean();
		var level = player.serverLevel();
		SkiMapSurvey.make(level, area, task -> server.tell(new TickTask(server.getTickCount(), task)),
				patch -> reply.accept(new SkiMapPartPayload(request, patch)),
				() -> cancelled.get() || player.hasDisconnected() || player.serverLevel() != level)
				.whenComplete((map, failure) -> server.execute(() -> {
					if (cancelled.get() || player.hasDisconnected() || player.serverLevel() != level) return;
					if (failure != null) Ski.LOGGER.error("Streaming map could not be made", failure);
					reply.accept(new SkiMapPartPayload(request, null));
				}));
	}
	@Override public Type<SkiMapStreamAskPayload> type() { return TYPE; }
}
