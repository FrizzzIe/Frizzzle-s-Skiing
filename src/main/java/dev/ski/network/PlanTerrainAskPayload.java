package dev.ski.network;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import dev.ski.Ski;
import dev.ski.core.route.Route;
import dev.ski.core.route.RouteRecommender;
import dev.ski.map.MapSurvey;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;

/** Requests bounded terrain for planning, without loading or generating chunks. */
public record PlanTerrainAskPayload(int request, MapAskPayload area) implements CustomPacketPayload {
	public static final Type<PlanTerrainAskPayload> TYPE = new Type<>(Ski.id("plan_terrain_ask"));
	public static final StreamCodec<FriendlyByteBuf, PlanTerrainAskPayload> CODEC = StreamCodec.ofMember(
			(value, buffer) -> { buffer.writeInt(value.request); MapAskPayload.CODEC.encode(buffer, value.area); },
			buffer -> new PlanTerrainAskPayload(buffer.readInt(), MapAskPayload.CODEC.decode(buffer)));
	private static final Map<ServerPlayer, int[]> ASKED = new WeakHashMap<>();

	public void answer(ServerPlayer player, Consumer<PlanTerrainPayload> reply) {
		var server = player.server;
		int[] asked = ASKED.computeIfAbsent(player, ignored -> new int[] {server.getTickCount() - 40, 0});
		if (asked[1] != 0 || server.getTickCount() - asked[0] < 40 || !valid(area, player.getX(), player.getZ())) return;
		asked[0] = server.getTickCount();
		asked[1] = 1;
		var level = player.serverLevel();
		MapSurvey.make(level, area, task -> server.tell(new TickTask(server.getTickCount(), task)), player.getBlockX(), player.getBlockZ())
				.whenComplete((map, failure) -> server.execute(() -> {
					asked[1] = 0;
					if (failure != null) Ski.LOGGER.warn("Route terrain could not be sampled", failure);
					else if (!player.hasDisconnected() && player.serverLevel() == level) reply.accept(new PlanTerrainPayload(request, map));
				}));
	}

	public static boolean valid(MapAskPayload area, double x, double z) {
		return area.scale() >= 2 && area.scale() <= 32 && area.half() * area.scale() <= RouteRecommender.REACH_MOST
				&& Math.abs((long) area.x()) <= 30_000_000 && Math.abs((long) area.z()) <= 30_000_000
				&& Math.abs(area.x() - x) <= Route.REACH_MOST && Math.abs(area.z() - z) <= Route.REACH_MOST;
	}

	@Override
	public Type<PlanTerrainAskPayload> type() { return TYPE; }
}
