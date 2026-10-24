package dev.ski.client;

import dev.ski.client.workshop.WorkshopPreview;
import net.minecraft.client.Minecraft;

public final class DevClientProbes implements ClientProbes {
	@Override
	public void tick(Minecraft mc) {
		WorkshopPreview.tick(mc);
	}
}
