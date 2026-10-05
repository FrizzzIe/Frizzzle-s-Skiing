package dev.ski.fabric;

import dev.ski.client.SkiClient;
import dev.ski.client.SkiModel;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;

public class SkiFabricClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		SkiClient.init();
		WorldRenderEvents.AFTER_ENTITIES.register(context -> SkiModel.renderFirstPerson(context.camera(), context.tickCounter().getGameTimeDeltaPartialTick(false)));
	}
}
