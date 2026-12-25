package dev.ski;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.resources.ResourceLocation;

public final class Ski {
	public static final String MOD_ID = "ski";
	public static final Logger LOGGER = LoggerFactory.getLogger("Frizzzle's Skiing");

	private Ski() {
	}

	public static ResourceLocation id(String path) {
		return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
	}
}
