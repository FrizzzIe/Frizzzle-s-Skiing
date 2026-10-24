package dev.ski.fabric;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.MixinEnvironment;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

/** Loads every class that a mixin is for, those of the client too, which no server run would. */
class MixinAuditTest {
	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void everyMixinApplies() {
		MixinEnvironment.getCurrentEnvironment().audit();
	}
}
