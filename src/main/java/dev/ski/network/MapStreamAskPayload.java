package dev.ski.network;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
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
public record MapStreamAskPayload(int request, @Nullable MapAskPayload area, @Nullable byte[] missingMask) implements CustomPacketPayload {
	public static final int STREAM_AGAIN = 2;
	private static final int MAX_MASK_BYTES = 4096;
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
		if (missingMask != null && missingMask.length > MAX_MASK_BYTES) {
			throw new IllegalArgumentException("Invalid map tile mask");
		}
	}

	public MapStreamAskPayload(int request, @Nullable MapAskPayload area) {
		this(request, area, null);
	}

	private static MapStreamAskPayload read(FriendlyByteBuf buffer) {
		int request = buffer.readVarInt();
		if (!buffer.readBoolean()) return new MapStreamAskPayload(request, null, null);
		MapAskPayload area = MapAskPayload.CODEC.decode(buffer);
		byte[] mask = buffer.readBoolean() ? buffer.readByteArray(MAX_MASK_BYTES) : null;
		return new MapStreamAskPayload(request, area, mask);
	}

	private void write(FriendlyByteBuf buffer) {
		buffer.writeVarInt(request).writeBoolean(area != null);
		if (area != null) {
			MapAskPayload.CODEC.encode(buffer, area);
			buffer.writeBoolean(missingMask != null);
			if (missingMask != null) buffer.writeByteArray(missingMask);
		}
	}

	/** Invoked only on the server thread. An obsolete worker can never send into a new request. */
	public void answer(ServerPlayer player, Consumer<MapPartPayload> reply) {
		var server = player.server;
		State state = ASKED.computeIfAbsent(player, ignored -> new State(server.getTickCount() - STREAM_AGAIN));
		if (area == null) {
			if (state.request == request) state.cancelled.set(true);
			return;
		}
		if (server.getTickCount() - state.tick < STREAM_AGAIN
				|| Math.abs((double) area.x() - player.getX()) > MapAskPayload.FURTHEST
				|| Math.abs((double) area.z() - player.getZ()) > MapAskPayload.FURTHEST) return;
		state.cancelled.set(true);
		state.tick = server.getTickCount();
		state.request = request;
		AtomicBoolean cancelled = state.cancelled = new AtomicBoolean();
		var level = player.serverLevel();
		MapSurvey.make(level, area, missingMask, task -> server.tell(new TickTask(server.getTickCount(), task)),
				patch -> reply.accept(new MapPartPayload(request, patch)),
				() -> cancelled.get() || player.hasDisconnected() || player.serverLevel() != level,
				player.getBlockX(), player.getBlockZ())
				.whenComplete((map, failure) -> server.execute(() -> {
					if (cancelled.get() || player.hasDisconnected() || player.serverLevel() != level) return;
					if (failure != null) Ski.LOGGER.error("Streaming map could not be made", failure);
					reply.accept(new MapPartPayload(request, null));
				}));
	}

	@Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (!(o instanceof MapStreamAskPayload that)) return false;
		return request == that.request && Objects.equals(area, that.area) && Arrays.equals(missingMask, that.missingMask);
	}

	@Override
	public int hashCode() {
		return 31 * Objects.hash(request, area) + Arrays.hashCode(missingMask);
	}

	@Override
	public Type<MapStreamAskPayload> type() { return TYPE; }
}
