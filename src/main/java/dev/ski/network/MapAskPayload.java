package dev.ski.network;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import dev.ski.Ski;
import dev.ski.core.route.Route;
import dev.ski.map.MapSurvey;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/**
 * Sent by a client whose player is looking at a map: the server has the country for it, and what the world
 * is made out of where there is none yet. It answers with a {@link MapPayload}.
 *
 * @param x     the block that the map is to be of the country around; and so {@code z}
 * @param scale how many blocks there are to be to the side of each cell of it
 * @param half  how many cells it is to go from the middle to each side
 */
public record MapAskPayload(int x, int z, int scale, int half) implements CustomPacketPayload {
	public static final Type<MapAskPayload> TYPE = new Type<>(Ski.id("map_ask"));
	public static final StreamCodec<ByteBuf, MapAskPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.INT, MapAskPayload::x, ByteBufCodecs.INT, MapAskPayload::z, ByteBufCodecs.VAR_INT, MapAskPayload::scale, ByteBufCodecs.VAR_INT, MapAskPayload::half,
			MapAskPayload::new);

	/**
	 * The most blocks that there may be to a cell, and the fewest and the most cells from the middle of a map to its side.
	 * A map is never more than 513 cells across, so the widest one costs no more to make than the narrowest.
	 */
	public static final int SCALE_MOST = 512, HALF_LEAST = 16, HALF_MOST = 256;
	/** No map is made of what is further than this from the player who asks, in blocks. */
	public static final int FURTHEST = 4 * Route.REACH_MOST;
	/** A player is not answered again until this many ticks after they last asked, nor while they are being answered. */
	public static final int AGAIN = 8;
	/** When each player last asked, as the tick of the server, and whether they are yet to be answered: the server's thread's alone. */
	private static final Map<ServerPlayer, int[]> ASKED = new WeakHashMap<>();

	/** As it is to be had: of cells that are a power of two of blocks, and not too many of them. */
	public MapAskPayload {
		scale = Integer.highestOneBit(Mth.clamp(scale, 1, SCALE_MOST));
		half = Mth.clamp(half, HALF_LEAST, HALF_MOST);
	}

	/** Align sample centres with the shared tile grid, including west/north of zero. */
	public static MapAskPayload aligned(int x, int z, int scale, int half) {
		MapAskPayload bounded = new MapAskPayload(x, z, scale, half);
		scale = bounded.scale;
		return new MapAskPayload(Math.floorDiv(x, scale) * scale + scale / 2,
				Math.floorDiv(z, scale) * scale + scale / 2, scale, bounded.half);
	}

	public boolean matches(MapPayload map) {
		return map.fromX() == x - half * scale - scale / 2 && map.fromZ() == z - half * scale - scale / 2
				&& map.scale() == scale && map.side() == 2 * half + 1;
	}

	/** Patch padding may extend past an edge, but no known cell may do so. */
	public boolean contains(MapPayload map) {
		long dx = (long) map.fromX() - ((long) x - half * scale - scale / 2);
		long dz = (long) map.fromZ() - ((long) z - half * scale - scale / 2);
		int side = 2 * half + 1;
		if (map.scale() != scale || dx < 0 || dz < 0 || dx % scale != 0 || dz % scale != 0
				|| dx / scale >= side || dz / scale >= side || map.side() > side) return false;
		for (int cell = 0; cell < map.land().length; cell++) if (map.seen(cell)
				&& (dx / scale + cell % map.side() >= side || dz / scale + cell / map.side() >= side)) return false;
		return true;
	}

	/** Had by a server from a player, who is answered in a while with the map. */
	public void answer(ServerPlayer player, Consumer<MapPayload> reply) {
		MinecraftServer server = player.server;
		int[] asked = ASKED.computeIfAbsent(player, whoever -> new int[] {server.getTickCount() - AGAIN, 0});
		if (asked[1] != 0 || server.getTickCount() - asked[0] < AGAIN || Math.abs(x - player.getX()) > FURTHEST || Math.abs(z - player.getZ()) > FURTHEST) {
			return;
		}
		asked[0] = server.getTickCount();
		asked[1] = 1;
		var level = player.serverLevel();
		MapSurvey.make(level, this, task -> server.tell(new TickTask(server.getTickCount(), task)), player.getBlockX(), player.getBlockZ())
				.whenComplete((map, thrown) -> server.execute(() -> {
					asked[1] = 0;
					if (thrown != null) {
						Ski.LOGGER.error("No map could be made", thrown);
					} else if (!player.hasDisconnected() && player.serverLevel() == level) {
						reply.accept(map);
					}
				}));
	}

	@Override
	public Type<MapAskPayload> type() {
		return TYPE;
	}
}
