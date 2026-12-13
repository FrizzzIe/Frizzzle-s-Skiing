package dev.ski.network;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.jetbrains.annotations.Nullable;

import dev.ski.platform.Platform;
import dev.ski.rider.GearItem;
import dev.ski.rider.Grab;
import dev.ski.rider.RiderState;
import dev.ski.workshop.WorkshopMenu;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/**
 * Every channel of the mod, which way it goes, and what the server does with what comes in on it.
 * The loaders register what is here and nothing else; the client says what it does with what it is sent through {@link Channel#receive}.
 */
public final class ModNetwork {
	/** The version of the channels a client and server must both have to play together. */
	public static final String VERSION = "3";
	/** The version of the channels that came later: either side goes without them where the other has none. */
	public static final String OPTIONAL_VERSION = "2";

	private static final Map<CustomPacketPayload.Type<?>, Channel<?>> CHANNELS = new LinkedHashMap<>();

	public static final Channel<WorkshopPayload> WORKSHOP = toServer(WorkshopPayload.TYPE, WorkshopPayload.CODEC, (payload, player) -> {
		if (player.containerMenu instanceof WorkshopMenu menu) menu.receive(player, payload, result -> send(player, result));
	});
	public static final Channel<WorkshopResultPayload> WORKSHOP_RESULT = toClient(WorkshopResultPayload.TYPE, WorkshopResultPayload.CODEC);
	public static final Channel<ToolPayload> TOOL = toServer(ToolPayload.TYPE, ToolPayload.CODEC, (payload, player) -> payload.apply(player));
	public static final Channel<StowPayload> STOW = toServer(StowPayload.TYPE, StowPayload.CODEC, (payload, player) -> GearItem.toggle(player));
	public static final Channel<AttitudePayload> ATTITUDE = add(new Channel<>(AttitudePayload.TYPE, AttitudePayload.CODEC, false, true,
			(payload, player) -> {
				RiderState.of(player).acceptServerAttitude(payload.rotation(), payload.switched(), Grab.of(payload.grab()), payload.crash());
				Platform.get().sendToTrackingAndSelf(player, payload.from(player));
			}));
	public static final Channel<ImpactPayload> IMPACT = toServer(ImpactPayload.TYPE, ImpactPayload.CODEC, (payload, player) -> payload.apply(player)).optional();
	public static final Channel<WayAskPayload> WAY_ASK = toServer(WayAskPayload.TYPE, WayAskPayload.CODEC,
			(payload, player) -> payload.answer(player, way -> send(player, way)));
	public static final Channel<WayPayload> WAY = toClient(WayPayload.TYPE, WayPayload.CODEC);
	public static final Channel<MapAskPayload> MAP_ASK = toServer(MapAskPayload.TYPE, MapAskPayload.CODEC,
			(payload, player) -> payload.answer(player, map -> send(player, map)));
	public static final Channel<MapPayload> MAP = toClient(MapPayload.TYPE, MapPayload.CODEC);

	public static final Channel<ProfileAskPayload> PROFILE_ASK = toServer(ProfileAskPayload.TYPE, ProfileAskPayload.CODEC, (payload, player) -> {
		if (Platform.get().canSend(player, ProfileWayPayload.TYPE)) payload.answer(player, way -> send(player, way));
	}).optional();
	public static final Channel<ProfileWayPayload> PROFILE_WAY = toClient(ProfileWayPayload.TYPE, ProfileWayPayload.CODEC).optional();
	public static final Channel<MapStreamAskPayload> MAP_STREAM_ASK = toServer(MapStreamAskPayload.TYPE, MapStreamAskPayload.CODEC, (payload, player) -> {
		if (Platform.get().canSend(player, MapPartPayload.TYPE)) payload.answer(player, part -> send(player, part));
	}).optional();
	public static final Channel<MapPartPayload> MAP_PART = toClient(MapPartPayload.TYPE, MapPartPayload.CODEC).optional();
	public static final Channel<PlanTerrainAskPayload> PLAN_TERRAIN_ASK = toServer(PlanTerrainAskPayload.TYPE, PlanTerrainAskPayload.CODEC,
			(payload, player) -> payload.answer(player, terrain -> send(player, terrain))).optional();
	public static final Channel<PlanTerrainPayload> PLAN_TERRAIN = toClient(PlanTerrainPayload.TYPE, PlanTerrainPayload.CODEC).optional();

	private ModNetwork() {
	}

	public static Collection<Channel<?>> all() {
		return Collections.unmodifiableCollection(CHANNELS.values());
	}

	public static Channel<?> channel(CustomPacketPayload.Type<?> type) {
		Channel<?> channel = CHANNELS.get(type);
		if (channel == null) throw new IllegalArgumentException("No channel for " + type.id());
		return channel;
	}

	public static void send(ServerPlayer player, CustomPacketPayload payload) {
		Platform.get().send(player, payload);
	}

	private static <T extends CustomPacketPayload> Channel<T> toServer(CustomPacketPayload.Type<T> type,
			StreamCodec<? super RegistryFriendlyByteBuf, T> codec, BiConsumer<T, ServerPlayer> handler) {
		return add(new Channel<>(type, codec, false, false, handler));
	}

	private static <T extends CustomPacketPayload> Channel<T> toClient(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec) {
		return add(new Channel<>(type, codec, false, true, null));
	}

	private static <T extends CustomPacketPayload> Channel<T> add(Channel<T> channel) {
		CHANNELS.put(channel.type, channel);
		return channel;
	}

	public static final class Channel<T extends CustomPacketPayload> {
		public final CustomPacketPayload.Type<T> type;
		public final StreamCodec<? super RegistryFriendlyByteBuf, T> codec;
		/** Whether a client or server without it may still join: then nothing is sent on it. */
		public final boolean optional;
		private final boolean toClient;
		@Nullable
		private final BiConsumer<T, ServerPlayer> server;
		@Nullable
		private Consumer<T> client;

		private Channel(CustomPacketPayload.Type<T> type, StreamCodec<? super RegistryFriendlyByteBuf, T> codec, boolean optional, boolean toClient,
				@Nullable BiConsumer<T, ServerPlayer> server) {
			this.type = type;
			this.codec = codec;
			this.optional = optional;
			this.toClient = toClient;
			this.server = server;
		}

		private Channel<T> optional() {
			return add(new Channel<>(type, codec, true, toClient, server));
		}

		public boolean toServer() {
			return server != null;
		}

		public boolean toClient() {
			return toClient;
		}

		/** Set by the client, as it starts, for what comes to it on this channel. */
		public void receive(Consumer<T> handler) {
			client = handler;
		}

		public void handleOnServer(T payload, ServerPlayer player) {
			if (server != null) server.accept(payload, player);
		}

		public void handleOnClient(T payload) {
			if (client != null) client.accept(payload);
		}
	}
}
