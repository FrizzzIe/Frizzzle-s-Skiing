package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;

class SkiTrickTest {
	private static final float EXACT = 1.0E-3F;

	@Test
	void skisKeepFollowingGroundTurningAtFiveHundredDegreesPerSecond() {
		float view = 0, heading = 0;
		for (int tick = 0; tick < 200; tick++) {
			view += 25;
			float turn = SkiPhysics.turn(view - heading, false);
			assertTrue(turn > 0, "skis reversed at tick " + tick);
			heading += turn;
			if (tick > 30) assertEquals(25, turn, EXACT);
		}
		assertEquals(25, SkiPhysics.turn(179, false), EXACT);
		assertEquals(-25, SkiPhysics.turn(-179, false), EXACT);
		assertEquals(24, SkiPhysics.turn(179, true), EXACT);
	}

	@Test
	void rotationBuildsUpAStepAtATimeAndCoastsDownWhenLessIsAsked() {
		assertEquals(2, SkiPhysics.spin(0, 18, 1), EXACT);
		assertEquals(18, SkiPhysics.spin(17, 18, 1), EXACT);
		assertEquals(3, SkiPhysics.spin(5, -18, 1), EXACT);
		assertEquals(10.8F, SkiPhysics.spin(18, 0, 1), EXACT);
		// Half stick asks for half the rate, and what there is beyond that goes as it would with the stick let go.
		assertEquals(14.4F, SkiPhysics.spin(18, 9, 1), EXACT);
		assertEquals(-14.4F, SkiPhysics.spin(-18, -9, 1), EXACT);
		// Set to turn faster, it builds up as much faster, and coasts down as it did.
		assertEquals(5, SkiPhysics.spin(0, 45, 2.5F), EXACT);
		assertEquals(27, SkiPhysics.spin(45, 0, 2.5F), EXACT);
	}

	@Test
	void theFastestTurningIsReachedInTheSameTimeHoweverFastItIsSetToBe() {
		for (int degrees : new int[] {60, 504, 1440}) {
			SkiState state = new SkiState();
			state.airRateScale = degrees / SkiPhysics.AIR_RATE;
			state.weight = 1;
			for (int tick = 0; tick < 12; tick++) SkiPhysics.turnInAir(state, 0, true);
			assertTrue(state.spin < degrees / 20F - EXACT);
			SkiPhysics.turnInAir(state, 0, true);
			assertEquals(degrees / 20F, state.spin, degrees * EXACT);
		}
	}

	@Test
	void tiltFromUprightCombinesBothAxes() {
		assertEquals(0, tilt(0, 0), EXACT);
		assertEquals(90, tilt(90, 0), EXACT);
		assertEquals(40, tilt(0, -40), EXACT);
		assertEquals(180, tilt(180, 0), 0.05F);
		assertEquals(60, tilt(45, 45), 0.01F);
		// Half over forwards and half over sideways is the right way up, facing the other way.
		assertEquals(0, tilt(180, 180), 0.1F);
		assertEquals(30, tilt(150, -180), 0.1F);
	}

	private static float tilt(float pitch, float roll) {
		Quaternionf attitude = new Quaternionf();
		SkiAttitude.rotateBody(attitude, pitch, 0, 0);
		SkiAttitude.rotateBody(attitude, 0, roll, 0);
		return SkiAttitude.tilt(attitude);
	}

	@Test
	void spinsAreCountedInHalfTurnsWithALittleForgivenAtTheEnd() {
		assertEquals(0, SkiPhysics.spun(0));
		assertEquals(0, SkiPhysics.spun(134));
		assertEquals(180, SkiPhysics.spun(135));
		assertEquals(-180, SkiPhysics.spun(-140));
		assertEquals(180, SkiPhysics.spun(314));
		assertEquals(360, SkiPhysics.spun(320));
		assertEquals(-720, SkiPhysics.spun(-700));
	}

	@Test
	void attitudePayloadSaysWhichWayAboutABoardIsRiddenAndOneFromBeforeThereWereBoardsIsStillRead() {
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			Quaternionf attitude = SkiAttitude.upright(-40);
			for (boolean switched : new boolean[] {true, false}) {
				SkiAttitudePayload.CODEC.encode(buffer, new SkiAttitudePayload(7, attitude, switched));
				SkiAttitudePayload decoded = SkiAttitudePayload.CODEC.decode(buffer);
				assertEquals(switched, decoded.switched());
				assertEquals(0, SkiAttitude.difference(attitude, decoded.rotation()), EXACT);
				assertEquals(0, buffer.readableBytes());
			}
			assertFalse(new SkiAttitudePayload(7, attitude).switched());
			buffer.writeVarInt(7);
			buffer.writeFloat(attitude.x).writeFloat(attitude.y).writeFloat(attitude.z).writeFloat(attitude.w);
			SkiAttitudePayload old = SkiAttitudePayload.CODEC.decode(buffer);
			assertEquals(7, old.skier());
			assertFalse(old.switched());
			assertEquals(0, SkiAttitude.difference(attitude, old.rotation()), EXACT);
			assertEquals(0, buffer.readableBytes());
		} finally {
			buffer.release();
		}
	}

	@Test
	void attitudePayloadCarriesTheWholeRotation() {
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			Quaternionf attitude = SkiAttitude.upright(123);
			SkiAttitude.rotateBody(attitude, -52.5F, 93.25F, 47);
			SkiAttitudePayload.CODEC.encode(buffer, new SkiAttitudePayload(7, attitude));
			SkiAttitudePayload decoded = SkiAttitudePayload.CODEC.decode(buffer);
			assertEquals(7, decoded.skier());
			assertEquals(attitude.x, decoded.x());
			assertEquals(attitude.y, decoded.y());
			assertEquals(attitude.z, decoded.z());
			assertEquals(attitude.w, decoded.w());
			assertEquals(0, SkiAttitude.difference(attitude, decoded.rotation()), EXACT);
			assertEquals(0, buffer.readableBytes());
		} finally {
			buffer.release();
		}
	}

	@Test
	void landingUsesAttitudeRatherThanTravelCounters() {
		SkiState state = new SkiState();
		state.flip = 720;
		state.wheel = -360;
		state.twist = 540;
		state.askew = -60;
		state.attitude.set(SkiAttitude.upright(97));
		SkiPhysics.land(state);
		assertFalse(state.crashed);
		assertEquals(2, state.landed);
		assertEquals(-1, state.rolled);
		assertEquals(540, state.spun);
		assertEquals(-1, state.corked);
		assertEquals(0, state.flip);
		assertEquals(0, state.wheel);
		assertEquals(0, state.twist);

		SkiState tilted = new SkiState();
		SkiAttitude.rotateBody(tilted.attitude, 0, 56, 0);
		SkiPhysics.land(tilted);
		assertTrue(tilted.crashed);
		assertEquals(0, tilted.landed);
	}

	@Test
	void twoHalfFlipsCanLandUprightWithoutBeingCountedAsTwoFullFlips() {
		SkiState state = new SkiState();
		SkiAttitude.rotateBody(state.attitude, 180, 0, 0);
		SkiAttitude.rotateBody(state.attitude, 0, 180, 0);
		state.flip = state.wheel = 180;
		SkiPhysics.land(state);
		assertFalse(state.crashed);
		assertEquals(0, state.landed);
		assertEquals(0, state.rolled);
		assertEquals(180, Math.abs(SkiAttitude.heading(state.attitude, 0)), 0.01F);
	}

	@Test
	void fullFlipsAllowASmallLandingShortfallButNotHalfATurn() {
		assertEquals(0, SkiPhysics.flipped(180));
		assertEquals(0, SkiPhysics.flipped(280));
		assertEquals(1, SkiPhysics.flipped(320));
		assertEquals(-1, SkiPhysics.flipped(-320));
		assertEquals(2, SkiPhysics.flipped(720));
	}

	@Test
	void bodyYawPreservesTheLandingTiltOfASkierAlreadyLeaningOver() {
		for (float tilt : new float[] {50, 60}) {
			SkiState state = new SkiState();
			SkiAttitude.rotateBody(state.attitude, 0, tilt, 0);
			state.yaw = 1;
			for (int i = 0; i < 30; i++) SkiPhysics.turnInAir(state, 0, false);
			assertEquals(tilt, SkiAttitude.tilt(state.attitude), 0.01F);
			SkiPhysics.land(state);
			assertEquals(tilt > 55, state.crashed);
		}
	}

	@Test
	void aJumpMeantToTurnOverLeavesTheGroundTurningAsFarAsItWasGoneDownFor() {
		SkiState state = new SkiState();
		state.gather = 1;
		state.readyWeight = -1;
		state.readySide = 0.5F;
		state.readyYaw = 1;
		SkiPhysics.throwOver(state, false);
		assertEquals(-10.8F, state.spin, EXACT);
		assertEquals(5.4F, state.wheeling, EXACT);
		assertEquals(10.2F, state.yawing, EXACT);
		// The air goes on from there, and not from nothing, for one whose weight is thrown as they meant.
		state.weight = -1;
		SkiPhysics.turnInAir(state, 0, false);
		assertEquals(-12.8F, state.spin, EXACT);
		// Half way down for it, half as much; and tucked, and set to turn faster, as much more as the air gives for that.
		state = new SkiState();
		state.gather = 0.5;
		state.readyYaw = 1;
		state.airRateScale = 2;
		SkiPhysics.throwOver(state, true);
		assertEquals(0.6F * 0.5F * 17 * 1.4F * 2, state.yawing, EXACT);
		// Where the weight is thrown is not by itself what a jump was meant for: that is said apart from it.
		state = new SkiState();
		state.gather = 1;
		state.weight = state.side = state.yaw = 1;
		SkiPhysics.throwOver(state, false);
		assertEquals(0, state.spin, EXACT);
		assertEquals(0, state.wheeling, EXACT);
		assertEquals(0, state.yawing, EXACT);
		// One who turns faster than that already is not slowed by it.
		state.readyYaw = 1;
		state.yawing = 15;
		SkiPhysics.throwOver(state, false);
		assertEquals(15, state.yawing, EXACT);
	}

	@Test
	void uprightLandingLimitIncludesTheBoundary() {
		for (float tilt : new float[] {54.99F, 55, 55.01F}) {
			SkiState state = new SkiState();
			SkiAttitude.rotateBody(state.attitude, 0, tilt, 0);
			SkiPhysics.land(state);
			assertEquals(tilt > 55, state.crashed, "landing at " + tilt + " degrees");
		}
	}
}
