package dev.ski.neoforge;

import dev.ski.Ski;
import dev.ski.SkiProbe;
import dev.ski.SkiStowPayload;
import dev.ski.client.SkiClient;
import dev.ski.client.SkiGuide;
import dev.ski.client.SkiModel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.data.event.GatherDataEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@Mod(value = Ski.MOD_ID, dist = Dist.CLIENT)
public class SkiNeoForgeClient {
	public SkiNeoForgeClient(IEventBus modBus) {
		SkiClient.init();
		SkiClient.stow = () -> PacketDistributor.sendToServer(SkiStowPayload.INSTANCE);
		SkiClient.tell = PacketDistributor::sendToServer;
		modBus.addListener(SkiNeoForgeClient::registerKeys);
		NeoForge.EVENT_BUS.addListener(SkiNeoForgeClient::renderSkis);
		// A data run has the classes of the client and no window: the place to try the mixins for it.
		modBus.addListener((GatherDataEvent event) -> SkiProbe.audit());
	}

	private static void registerKeys(RegisterKeyMappingsEvent event) {
		event.register(SkiClient.STOW);
		event.register(SkiClient.LEAN_FORWARD);
		event.register(SkiClient.LEAN_BACK);
		event.register(SkiGuide.ROUTE);
	}

	private static void renderSkis(RenderLevelStageEvent event) {
		if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
			float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
			SkiModel.renderFirstPerson(event.getCamera(), partialTick);
			SkiGuide.render(event.getCamera(), partialTick);
		}
	}
}
