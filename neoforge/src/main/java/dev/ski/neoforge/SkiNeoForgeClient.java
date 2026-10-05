package dev.ski.neoforge;

import dev.ski.Ski;
import dev.ski.SkiProbe;
import dev.ski.client.SkiClient;
import dev.ski.client.SkiModel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.data.event.GatherDataEvent;

@Mod(value = Ski.MOD_ID, dist = Dist.CLIENT)
public class SkiNeoForgeClient {
	public SkiNeoForgeClient(IEventBus modBus) {
		SkiClient.init();
		NeoForge.EVENT_BUS.addListener(SkiNeoForgeClient::renderSkis);
		// A data run has the classes of the client and no window: the place to try the mixins for it.
		modBus.addListener((GatherDataEvent event) -> SkiProbe.audit());
	}

	private static void renderSkis(RenderLevelStageEvent event) {
		if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
			SkiModel.renderFirstPerson(event.getCamera(), event.getPartialTick().getGameTimeDeltaPartialTick(false));
		}
	}
}
