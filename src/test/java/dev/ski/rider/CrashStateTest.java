package dev.ski.rider;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.core.rider.Penalties;
import dev.ski.core.terrain.Surface;
import dev.ski.network.AttitudePayload;
import dev.ski.network.ImpactPayload;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class CrashStateTest {
	@Test
	void attitudePayloadRoundTripsAllCrashCodesAndPreservesPreGrabCompatibility() {
		for (int crash = 0; crash <= 5; crash++) {
			for (Grab grab : new Grab[] {null, Grab.MELON, Grab.JAPAN}) {
				AttitudePayload sent = new AttitudePayload(11, Attitude.upright(45), true, grab, crash);
				ByteBuf buf = Unpooled.buffer();
				AttitudePayload.CODEC.encode(buf, sent);
				AttitudePayload got = AttitudePayload.CODEC.decode(buf);
				assertEquals(11, got.skier());
				assertTrue(got.switched());
				assertEquals(Grab.code(grab), got.grab());
				assertEquals(crash, got.crash());
				assertEquals(0, buf.readableBytes());
				buf.release();
			}
		}

		// Legacy packet without the trailing grab+crash byte still decodes cleanly with crash=0.
		ByteBuf legacy = Unpooled.buffer();
		AttitudePayload.CODEC.encode(legacy, new AttitudePayload(3, new Quaternionf(), false));
		legacy.writerIndex(legacy.writerIndex() - 1);
		AttitudePayload decoded = AttitudePayload.CODEC.decode(legacy);
		assertEquals(0, decoded.grab());
		assertEquals(0, decoded.crash());
		legacy.release();
	}

	@Test
	void impactPayloadRoundTripsAllFields() {
		ImpactPayload sent = new ImpactPayload((byte) 1, 0.92F, 12.5F, (byte) 3, (byte) 2, 0.6F, -0.8F);
		ByteBuf buf = Unpooled.buffer();
		ImpactPayload.CODEC.encode(buf, sent);
		ImpactPayload got = ImpactPayload.CODEC.decode(buf);
		assertEquals(sent, got);
		assertEquals(0, buf.readableBytes());
		buf.release();
	}

	@Test
	void crashStateMachineEncodesPhasesDirectionsAndResets() {
		RiderState state = new RiderState();
		assertFalse(state.isCrashing());
		assertEquals(0, state.crashCode());

		Penalties.SurfaceProfile snow = Penalties.surfaceProfile(Surface.SNOW, 0, Penalties.SNOW_NONE, false);
		Penalties.SurfaceProfile ice = Penalties.surfaceProfile(Surface.ICE, 0, Penalties.SNOW_NONE, false);

		state.store = 1.5;
		state.gather = 0.8;
		state.startCrash(Penalties.CrashCause.IMPACT, 0.7F, -1F, snow);
		assertTrue(state.isCrashing());
		assertEquals(RiderState.CrashPhase.TUMBLE, state.crashPhase);
		assertEquals(1, state.crashCode());
		assertEquals(0.0, state.store);
		assertEquals(0.0, state.gather);

		state.crashPhase = RiderState.CrashPhase.GETUP;
		assertTrue(state.isCrashing());
		assertEquals(3, state.crashCode());

		state.crashDir = 1F;
		assertEquals(4, state.crashCode());

		state.crashPhase = RiderState.CrashPhase.RECOVER;
		assertFalse(state.isCrashing());
		assertTrue(state.inRecovery());
		assertEquals(5, state.crashCode());

		state.startCrash(Penalties.CrashCause.WALL, 0.9F, 1F, ice);
		assertEquals(60, state.crashMaxTicks);
		assertEquals(2, state.crashCode());

		state.resetCrash();
		assertEquals(RiderState.CrashPhase.NONE, state.crashPhase);
		assertFalse(state.isCrashing());
		assertEquals(0, state.crashCode());
	}

	@Test
	void weightedSlopeReferenceAllowsDownhillLeanAndPenalizesEdgeCatch() {
		double g30 = Math.tan(Math.toRadians(30.0));
		Penalties.SurfaceProfile snow = Penalties.surfaceProfile(Surface.SNOW, 0.0, Penalties.SNOW_NONE, false);

		// Skier leaning forward 22 deg down a 30 deg downhill slope along +Z (gradZ < 0): clean in weighted slope frame.
		RiderState state = new RiderState();
		state.attitude.set(new Quaternionf().rotationX(22F * Mth.DEG_TO_RAD));
		Quaternionf ref = Tricks.referenceFrame(0, -g30, 0, 0.8);
		Quaternionf relAtt = new Quaternionf(ref).mul(state.attitude);
		Vector3f relVel = ref.transform(new Vector3f(0F, (float) (-0.8 * g30), 0.8F));
		Penalties.LandingEval downhill = Tricks.land(state, relAtt, relVel.x, relVel.z, 0.25, snow);
		assertFalse(state.crashed);
		assertEquals(Penalties.Grade.CLEAN, downhill.grade());

		// Skier traversing across a 30 deg slope (+X) while upright with skis pointed along +X: gravity weighting keeps it clean.
		state = new RiderState();
		state.attitude.set(Attitude.upright(-90F));
		ref = Tricks.referenceFrame(0, -g30, 0.8, 0);
		relAtt = new Quaternionf(ref).mul(state.attitude);
		relVel = ref.transform(new Vector3f(0.8F, 0F, 0F));
		Penalties.LandingEval traverse = Tricks.land(state, relAtt, relVel.x, relVel.z, 0.2, snow);
		assertFalse(state.crashed);
		assertEquals(Penalties.Grade.CLEAN, traverse.grade());

		// Skier landing sideways (88 deg yawed relative to travel at 1.0 b/t): catches edge and crashes.
		state = new RiderState();
		state.attitude.set(Attitude.upright(88F));
		Penalties.LandingEval edgeCrash = Tricks.land(state, state.attitude, 0.0, 1.0, 0.2, snow);
		assertTrue(state.crashed);
		assertEquals(Penalties.CrashCause.EDGE_CATCH, edgeCrash.cause());
	}

	@Test
	void serverRiderStateSkipsClientAnimationRigUntilRequested() {
		RiderState server = new RiderState(false);
		assertNull(server.shown, "Dedicated server RiderState must not allocate client Shown rig");
		assertDoesNotThrow(() -> server.turnAbout());
		assertNotNull(server.shown(), "Lazy accessor constructs Shown on demand");
		assertNotNull(server.shown);

		RiderState client = new RiderState(true);
		assertNotNull(client.shown);
	}
}
