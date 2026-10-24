package dev.ski;

import java.util.List;

import dev.ski.probe.RideProbe;
import dev.ski.probe.WorkshopProbe;
import dev.ski.registry.ModItems;
import dev.ski.workshop.Workshop;
import dev.ski.workshop.WorkshopMenu;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.ItemLike;

/** What each loader does as it starts, on either side, and on each event it is told of: the loaders only pass these on. */
public final class CommonSetup {
	/** The registries the mod adds to, in the order they are filled. */
	public static final List<ResourceKey<? extends Registry<?>>> REGISTRIES = List.of(Registries.BLOCK, Registries.BLOCK_ENTITY_TYPE, Registries.MENU,
			Registries.ITEM);

	private CommonSetup() {
	}

	/** Adds what the mod has to one of {@link #REGISTRIES}. */
	public static void register(ResourceKey<? extends Registry<?>> registry) {
		if (registry.equals(Registries.BLOCK)) {
			Workshop.blocks();
		} else if (registry.equals(Registries.BLOCK_ENTITY_TYPE)) {
			Workshop.entities();
		} else if (registry.equals(Registries.MENU)) {
			Workshop.menus(new MenuType<>(WorkshopMenu::new, FeatureFlags.VANILLA_SET));
		} else if (registry.equals(Registries.ITEM)) {
			ModItems.register();
			Workshop.items();
		}
	}

	/** What goes in the creative tab of tools and utilities. */
	public static List<ItemLike> tools() {
		return List.of(ModItems.SKIS, ModItems.SNOWBOARD, Workshop.BENCH_ITEM, Workshop.RACK_ITEM, Workshop.SPRAY, Workshop.BRUSH, Workshop.PIGMENT);
	}

	public static void serverStarted(MinecraftServer server) {
		RideProbe.onServerStarted(server);
		WorkshopProbe.start(server);
	}

	public static void serverTick(MinecraftServer server) {
		WorkshopProbe.tick(server);
	}
}
