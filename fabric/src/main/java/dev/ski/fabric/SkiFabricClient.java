package dev.ski.fabric;

import dev.ski.SkiFlipPayload;
import dev.ski.SkiStowPayload;
import dev.ski.client.SkiClient;
import dev.ski.client.SkiGuide;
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
		KeyBindingHelper.registerKeyBinding(SkiGuide.ROUTE);
		SkiClient.stow = () -> {
			if (ClientPlayNetworking.canSend(SkiStowPayload.TYPE)) {
				ClientPlayNetworking.send(SkiStowPayload.INSTANCE);
			}
		};
		SkiClient.tell = payload -> {
			if (ClientPlayNetworking.canSend(SkiFlipPayload.TYPE)) {
				ClientPlayNetworking.send(payload);
			}
		};
		ClientPlayNetworking.registerGlobalReceiver(SkiFlipPayload.TYPE, (payload, context) -> {
			if (context.client().level != null) {
				payload.seen(context.client().level);
			}
		});
		WorldRenderEvents.AFTER_ENTITIES.register(context -> {
			float partialTick = context.tickCounter().getGameTimeDeltaPartialTick(false);
			SkiModel.renderFirstPerson(context.camera(), partialTick);
			SkiGuide.render(context.camera(), partialTick);
		});
	}
}
