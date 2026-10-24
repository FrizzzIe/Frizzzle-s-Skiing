package dev.ski.registry;

import dev.ski.Ski;
import dev.ski.rider.Gear;
import dev.ski.rider.GearItem;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;

public final class ModItems {
	public static final Item SKIS = new GearItem(Gear.SKIS, new Item.Properties().stacksTo(1));
	public static final Item SNOWBOARD = new GearItem(Gear.BOARD, new Item.Properties().stacksTo(1));

	private ModItems() {
	}

	/** To be called by the loader while the item registry is open. */
	public static void register() {
		Registry.register(BuiltInRegistries.ITEM, Ski.id("skis"), SKIS);
		Registry.register(BuiltInRegistries.ITEM, Ski.id("snowboard"), SNOWBOARD);
	}
}
