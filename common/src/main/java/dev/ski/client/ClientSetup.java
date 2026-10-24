package dev.ski.client;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;

import dev.ski.client.config.ClientConfig;
import dev.ski.client.guide.RouteGuide;
import dev.ski.client.map.MapHud;
import dev.ski.client.render.BoardTextures;
import dev.ski.client.render.GearModel;
import dev.ski.client.terrain.LodTerrain;
import dev.ski.client.workshop.WorkshopClient;
import dev.ski.client.workshop.WorkshopPreview;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/** What the client of each loader does as it starts, and on each event it is told of: the loaders only pass these on. */
public final class ClientSetup {
	public static final List<KeyMapping> KEYS = List.of(RiderClient.STOW, RiderClient.LEAN_FORWARD, RiderClient.LEAN_BACK, RiderClient.LEAN_LEFT,
			RiderClient.LEAN_RIGHT, RiderClient.GRAB, RouteGuide.ROUTE, MapHud.MAP);

	private ClientSetup() {
	}

	public static void init(Predicate<String> modLoaded, Path configDir) {
		RiderClient.init();
		WorkshopClient.init();
		ClientNetwork.init();
		LodTerrain.init(modLoaded);
		ClientConfig.load(configDir);
	}

	public static void tick(Minecraft minecraft) {
		WorkshopPreview.tick(minecraft);
	}

	/** Once the entities of the world have been drawn. */
	public static void renderWorld(Camera camera, float partialTick) {
		GearModel.renderFirstPerson(camera, partialTick);
		RouteGuide.render(camera, partialTick);
	}

	public static void renderHud(GuiGraphics graphics, float partialTick) {
		MapHud.hud(graphics, partialTick);
	}

	public static void resourcesReloaded() {
		BoardTextures.clear();
	}

	public static void disconnected() {
		BoardTextures.clear();
		MapHud.disconnect();
	}

	public static void stopping() {
		MapHud.saveBeforeExit();
	}
}
