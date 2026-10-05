package dev.ski;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

public final class SkiItems {
	public static final Item SKIS = new SkisItem(new Item.Properties().stacksTo(1));

	private SkiItems() {
	}

	/** To be called by the loader while the item registry is open. */
	public static void register() {
		Registry.register(BuiltInRegistries.ITEM, Ski.id("skis"), SKIS);
	}
}
