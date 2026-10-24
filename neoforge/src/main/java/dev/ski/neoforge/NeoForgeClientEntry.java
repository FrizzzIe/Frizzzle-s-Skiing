package dev.ski.neoforge;

import dev.ski.Ski;
import dev.ski.client.ClientSetup;
import dev.ski.client.config.ConfigScreen;
import dev.ski.client.workshop.WorkshopRenderer;
import dev.ski.client.workshop.WorkshopScreen;
import dev.ski.platform.ClientPlatform;
import dev.ski.probe.RideProbe;
import dev.ski.workshop.Workshop;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.data.event.GatherDataEvent;
import net.neoforged.neoforge.event.GameShuttingDownEvent;

@Mod(value = Ski.MOD_ID, dist = Dist.CLIENT)
public class NeoForgeClientEntry {
	public NeoForgeClientEntry(IEventBus modBus, ModContainer container) {
		ClientPlatform.install(new NeoForgeClientPlatform());
		ClientSetup.init(ModList.get()::isLoaded, FMLPaths.CONFIGDIR.get());
		container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new ConfigScreen(parent));
		modBus.addListener((RegisterKeyMappingsEvent event) -> ClientSetup.KEYS.forEach(event::register));
		modBus.addListener((RegisterMenuScreensEvent event) -> event.register(Workshop.MENU, WorkshopScreen::new));
		modBus.addListener((EntityRenderersEvent.RegisterRenderers event) -> event.registerBlockEntityRenderer(Workshop.ENTITY, WorkshopRenderer::new));
		modBus.addListener((RegisterClientReloadListenersEvent event) -> event.registerReloadListener((ResourceManagerReloadListener) manager -> ClientSetup.resourcesReloaded()));
		NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> ClientSetup.tick(Minecraft.getInstance()));
		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> ClientSetup.disconnected());
		NeoForge.EVENT_BUS.addListener((GameShuttingDownEvent event) -> ClientSetup.stopping());
		NeoForge.EVENT_BUS.addListener((RenderGuiEvent.Post event) -> ClientSetup.renderHud(event.getGuiGraphics(), event.getPartialTick().getGameTimeDeltaPartialTick(false)));
		NeoForge.EVENT_BUS.addListener(NeoForgeClientEntry::renderWorld);
		// A data run has the classes of the client and no window: the place to try the mixins for it.
		modBus.addListener((GatherDataEvent event) -> RideProbe.audit());
	}

	private static void renderWorld(RenderLevelStageEvent event) {
		if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES)
			ClientSetup.renderWorld(event.getCamera(), event.getPartialTick().getGameTimeDeltaPartialTick(false));
	}
}
