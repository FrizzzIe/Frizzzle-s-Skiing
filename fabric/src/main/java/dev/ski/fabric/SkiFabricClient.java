package dev.ski.fabric;

import dev.ski.SkiStowPayload;
import dev.ski.client.SkiClient;
import dev.ski.client.SkiModel;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;

public class SkiFabricClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		SkiClient.init();
		KeyBindingHelper.registerKeyBinding(SkiClient.STOW);
		KeyBindingHelper.registerKeyBinding(SkiClient.LEAN_FORWARD);
		KeyBindingHelper.registerKeyBinding(SkiClient.LEAN_BACK);
		SkiClient.stow = () -> {
			if (ClientPlayNetworking.canSend(SkiStowPayload.TYPE)) {
				ClientPlayNetworking.send(SkiStowPayload.INSTANCE);
			}
		};
		WorldRenderEvents.AFTER_ENTITIES.register(context -> SkiModel.renderFirstPerson(context.camera(), context.tickCounter().getGameTimeDeltaPartialTick(false)));
	}
}
