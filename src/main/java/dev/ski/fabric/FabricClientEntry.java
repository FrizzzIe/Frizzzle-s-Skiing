package dev.ski.fabric;

import dev.ski.Ski;
import dev.ski.client.ClientSetup;
import dev.ski.client.workshop.WorkshopRenderer;
import dev.ski.client.workshop.WorkshopScreen;
import dev.ski.network.ModNetwork;
import dev.ski.platform.ClientPlatform;
import dev.ski.workshop.Workshop;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;

public class FabricClientEntry implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ClientPlatform.install(new FabricClientPlatform());
		ClientSetup.init(FabricLoader.getInstance()::isModLoaded, FabricLoader.getInstance().getConfigDir());
		for (ModNetwork.Channel<?> channel : ModNetwork.all()) {
			if (channel.toClient()) receive(channel);
		}
		ClientSetup.KEYS.forEach(KeyBindingHelper::registerKeyBinding);
		MenuScreens.register(Workshop.MENU, WorkshopScreen::new);
		BlockEntityRendererRegistry.register(Workshop.ENTITY, WorkshopRenderer::new);
		ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
			@Override
			public ResourceLocation getFabricId() {
				return Ski.id("board_textures");
			}

			@Override
			public void onResourceManagerReload(ResourceManager manager) {
				ClientSetup.resourcesReloaded();
			}
		});
		ClientTickEvents.END_CLIENT_TICK.register(ClientSetup::tick);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientSetup.disconnected());
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> ClientSetup.stopping());
		HudRenderCallback.EVENT.register((graphics, tickCounter) -> ClientSetup.renderHud(graphics, tickCounter.getGameTimeDeltaPartialTick(false)));
		WorldRenderEvents.AFTER_ENTITIES.register(context -> ClientSetup.renderWorld(context.camera(), context.tickCounter().getGameTimeDeltaPartialTick(false)));
	}

	private static <T extends CustomPacketPayload> void receive(ModNetwork.Channel<T> channel) {
		ClientPlayNetworking.registerGlobalReceiver(channel.type, (payload, context) -> channel.handleOnClient(payload));
	}
}
