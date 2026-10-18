package dev.ski.fabric;

import dev.ski.SkiAskPayload;
import dev.ski.SkiProfileAskPayload;
import dev.ski.SkiProfileWayPayload;
import dev.ski.SkiAttitudePayload;
import dev.ski.SkiMapAskPayload;
import dev.ski.SkiMapPayload;
import dev.ski.SkiMapPartPayload;
import dev.ski.SkiMapStreamAskPayload;
import dev.ski.SkiPlanTerrainAskPayload;
import dev.ski.SkiPlanTerrainPayload;
import dev.ski.SkiStowPayload;
import dev.ski.SkiWayPayload;
import dev.ski.client.SkiClient;
import dev.ski.client.SkiConfig;
import dev.ski.client.SkiGuide;
import dev.ski.client.SkiMap;
import dev.ski.client.SkiModel;
import dev.ski.client.SkiLodTerrain;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

public class SkiFabricClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		SkiClient.init();
		dev.ski.client.WorkshopClient.init();
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(dev.ski.client.WorkshopPreview::tick);
		net.minecraft.client.gui.screens.MenuScreens.register(dev.ski.paint.Workshop.MENU, dev.ski.client.WorkshopScreen::new);
		net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry.register(dev.ski.paint.Workshop.ENTITY, dev.ski.client.WorkshopRenderer::new);
		dev.ski.client.WorkshopClient.send = ClientPlayNetworking::send;
		dev.ski.client.WorkshopClient.tool = ClientPlayNetworking::send;
		ClientPlayNetworking.registerGlobalReceiver(dev.ski.paint.WorkshopResult.TYPE, (payload, context) -> dev.ski.client.WorkshopClient.result(payload));
		net.fabricmc.fabric.api.resource.ResourceManagerHelper.get(net.minecraft.server.packs.PackType.CLIENT_RESOURCES).registerReloadListener(new net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener() {
			@Override public net.minecraft.resources.ResourceLocation getFabricId() { return dev.ski.Ski.id("board_textures"); }
			@Override public void onResourceManagerReload(net.minecraft.server.packs.resources.ResourceManager manager) { dev.ski.client.BoardTextures.clear(); }
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> dev.ski.client.BoardTextures.clear());
		SkiLodTerrain.init(FabricLoader.getInstance()::isModLoaded);
		SkiConfig.load(FabricLoader.getInstance().getConfigDir());
		KeyBindingHelper.registerKeyBinding(SkiClient.STOW);
		KeyBindingHelper.registerKeyBinding(SkiClient.LEAN_FORWARD);
		KeyBindingHelper.registerKeyBinding(SkiClient.LEAN_BACK);
		KeyBindingHelper.registerKeyBinding(SkiClient.LEAN_LEFT);
		KeyBindingHelper.registerKeyBinding(SkiClient.LEAN_RIGHT);
		KeyBindingHelper.registerKeyBinding(SkiClient.GRAB);
		KeyBindingHelper.registerKeyBinding(SkiGuide.ROUTE);
		KeyBindingHelper.registerKeyBinding(SkiMap.MAP);
		SkiClient.stow = () -> {
			if (ClientPlayNetworking.canSend(SkiStowPayload.TYPE)) {
				ClientPlayNetworking.send(SkiStowPayload.INSTANCE);
			}
		};
		SkiClient.tell = payload -> {
			if (ClientPlayNetworking.canSend(SkiAttitudePayload.TYPE)) {
				ClientPlayNetworking.send(payload);
			}
		};
		ClientPlayNetworking.registerGlobalReceiver(SkiAttitudePayload.TYPE, (payload, context) -> {
			if (context.client().level != null) {
				payload.seen(context.client().level);
			}
		});
		SkiGuide.ask = payload -> {
			if (!ClientPlayNetworking.canSend(SkiAskPayload.TYPE)) {
				return false;
			}
			ClientPlayNetworking.send(payload);
			return true;
		};
		SkiGuide.askProfile = payload -> {
			if (!ClientPlayNetworking.canSend(SkiProfileAskPayload.TYPE)) return false;
			ClientPlayNetworking.send(payload);
			return true;
		};
		ClientPlayNetworking.registerGlobalReceiver(SkiProfileWayPayload.TYPE, (payload, context) -> SkiGuide.planned(payload));
		ClientPlayNetworking.registerGlobalReceiver(SkiWayPayload.TYPE, (payload, context) -> SkiGuide.planned(payload));
		SkiGuide.askTerrain = payload -> {
			if (!ClientPlayNetworking.canSend(SkiPlanTerrainAskPayload.TYPE)) return false;
			ClientPlayNetworking.send(payload);
			return true;
		};
		ClientPlayNetworking.registerGlobalReceiver(SkiPlanTerrainPayload.TYPE, (payload, context) -> SkiGuide.terrain(payload));
		SkiMap.ask = payload -> {
			if (!ClientPlayNetworking.canSend(SkiMapAskPayload.TYPE)) {
				return false;
			}
			ClientPlayNetworking.send(payload);
			return true;
		};
		ClientPlayNetworking.registerGlobalReceiver(SkiMapPayload.TYPE, (payload, context) -> SkiMap.had(payload));
		SkiMap.streamAsk = payload -> {
			if (Minecraft.getInstance().getConnection() == null || !ClientPlayNetworking.canSend(SkiMapStreamAskPayload.TYPE)) return false;
			ClientPlayNetworking.send(payload);
			return true;
		};
		ClientPlayNetworking.registerGlobalReceiver(SkiMapPartPayload.TYPE, (payload, context) -> SkiMap.part(payload));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> SkiMap.disconnect());
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> SkiMap.saveBeforeExit());
		HudRenderCallback.EVENT.register((graphics, tickCounter) -> SkiMap.hud(graphics, tickCounter.getGameTimeDeltaPartialTick(false)));
		WorldRenderEvents.AFTER_ENTITIES.register(context -> {
			float partialTick = context.tickCounter().getGameTimeDeltaPartialTick(false);
			SkiModel.renderFirstPerson(context.camera(), partialTick);
			SkiGuide.render(context.camera(), partialTick);
		});
	}
}
