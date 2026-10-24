package dev.ski.fabric;

import dev.ski.client.RiderClient;
import dev.ski.client.config.ClientConfig;
import dev.ski.client.guide.RouteGuide;
import dev.ski.client.map.MapHud;
import dev.ski.client.render.GearModel;
import dev.ski.client.terrain.LodTerrain;
import dev.ski.network.AttitudePayload;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPartPayload;
import dev.ski.network.MapPayload;
import dev.ski.network.MapStreamAskPayload;
import dev.ski.network.PlanTerrainAskPayload;
import dev.ski.network.PlanTerrainPayload;
import dev.ski.network.ProfileAskPayload;
import dev.ski.network.ProfileWayPayload;
import dev.ski.network.StowPayload;
import dev.ski.network.WayAskPayload;
import dev.ski.network.WayPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

public class FabricClientEntry implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		RiderClient.init();
		dev.ski.client.workshop.WorkshopClient.init();
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(dev.ski.client.workshop.WorkshopPreview::tick);
		net.minecraft.client.gui.screens.MenuScreens.register(dev.ski.workshop.Workshop.MENU, dev.ski.client.workshop.WorkshopScreen::new);
		net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry.register(dev.ski.workshop.Workshop.ENTITY, dev.ski.client.workshop.WorkshopRenderer::new);
		dev.ski.client.workshop.WorkshopClient.send = ClientPlayNetworking::send;
		dev.ski.client.workshop.WorkshopClient.tool = ClientPlayNetworking::send;
		ClientPlayNetworking.registerGlobalReceiver(dev.ski.network.WorkshopResultPayload.TYPE, (payload, context) -> dev.ski.client.workshop.WorkshopClient.result(payload));
		net.fabricmc.fabric.api.resource.ResourceManagerHelper.get(net.minecraft.server.packs.PackType.CLIENT_RESOURCES).registerReloadListener(new net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener() {
			@Override public net.minecraft.resources.ResourceLocation getFabricId() { return dev.ski.Ski.id("board_textures"); }
			@Override public void onResourceManagerReload(net.minecraft.server.packs.resources.ResourceManager manager) { dev.ski.client.render.BoardTextures.clear(); }
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> dev.ski.client.render.BoardTextures.clear());
		LodTerrain.init(FabricLoader.getInstance()::isModLoaded);
		ClientConfig.load(FabricLoader.getInstance().getConfigDir());
		KeyBindingHelper.registerKeyBinding(RiderClient.STOW);
		KeyBindingHelper.registerKeyBinding(RiderClient.LEAN_FORWARD);
		KeyBindingHelper.registerKeyBinding(RiderClient.LEAN_BACK);
		KeyBindingHelper.registerKeyBinding(RiderClient.LEAN_LEFT);
		KeyBindingHelper.registerKeyBinding(RiderClient.LEAN_RIGHT);
		KeyBindingHelper.registerKeyBinding(RiderClient.GRAB);
		KeyBindingHelper.registerKeyBinding(RouteGuide.ROUTE);
		KeyBindingHelper.registerKeyBinding(MapHud.MAP);
		RiderClient.stow = () -> {
			if (ClientPlayNetworking.canSend(StowPayload.TYPE)) {
				ClientPlayNetworking.send(StowPayload.INSTANCE);
			}
		};
		RiderClient.tell = payload -> {
			if (ClientPlayNetworking.canSend(AttitudePayload.TYPE)) {
				ClientPlayNetworking.send(payload);
			}
		};
		ClientPlayNetworking.registerGlobalReceiver(AttitudePayload.TYPE, (payload, context) -> {
			if (context.client().level != null) {
				payload.seen(context.client().level);
			}
		});
		RouteGuide.ask = payload -> {
			if (!ClientPlayNetworking.canSend(WayAskPayload.TYPE)) {
				return false;
			}
			ClientPlayNetworking.send(payload);
			return true;
		};
		RouteGuide.askProfile = payload -> {
			if (!ClientPlayNetworking.canSend(ProfileAskPayload.TYPE)) return false;
			ClientPlayNetworking.send(payload);
			return true;
		};
		ClientPlayNetworking.registerGlobalReceiver(ProfileWayPayload.TYPE, (payload, context) -> RouteGuide.planned(payload));
		ClientPlayNetworking.registerGlobalReceiver(WayPayload.TYPE, (payload, context) -> RouteGuide.planned(payload));
		RouteGuide.askTerrain = payload -> {
			if (!ClientPlayNetworking.canSend(PlanTerrainAskPayload.TYPE)) return false;
			ClientPlayNetworking.send(payload);
			return true;
		};
		ClientPlayNetworking.registerGlobalReceiver(PlanTerrainPayload.TYPE, (payload, context) -> RouteGuide.terrain(payload));
		MapHud.ask = payload -> {
			if (!ClientPlayNetworking.canSend(MapAskPayload.TYPE)) {
				return false;
			}
			ClientPlayNetworking.send(payload);
			return true;
		};
		ClientPlayNetworking.registerGlobalReceiver(MapPayload.TYPE, (payload, context) -> MapHud.had(payload));
		MapHud.streamAsk = payload -> {
			if (Minecraft.getInstance().getConnection() == null || !ClientPlayNetworking.canSend(MapStreamAskPayload.TYPE)) return false;
			ClientPlayNetworking.send(payload);
			return true;
		};
		ClientPlayNetworking.registerGlobalReceiver(MapPartPayload.TYPE, (payload, context) -> MapHud.part(payload));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> MapHud.disconnect());
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> MapHud.saveBeforeExit());
		HudRenderCallback.EVENT.register((graphics, tickCounter) -> MapHud.hud(graphics, tickCounter.getGameTimeDeltaPartialTick(false)));
		WorldRenderEvents.AFTER_ENTITIES.register(context -> {
			float partialTick = context.tickCounter().getGameTimeDeltaPartialTick(false);
			GearModel.renderFirstPerson(context.camera(), partialTick);
			RouteGuide.render(context.camera(), partialTick);
		});
	}
}
