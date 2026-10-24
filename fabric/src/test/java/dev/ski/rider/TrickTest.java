package dev.ski.rider;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.network.AttitudePayload;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;

class TrickTest {
	private static final float EXACT = 1.0E-3F;

	@Test
	void skisKeepFollowingGroundTurningAtFiveHundredDegreesPerSecond() {
		float view = 0, heading = 0;
		for (int tick = 0; tick < 200; tick++) {
			view += 25;
			float turn = Physics.turn(view - heading, false);
			assertTrue(turn > 0, "skis reversed at tick " + tick);
			heading += turn;
			if (tick > 30) assertEquals(25, turn, EXACT);
		}
		assertEquals(25, Physics.turn(179, false), EXACT);
		assertEquals(-25, Physics.turn(-179, false), EXACT);
		assertEquals(24, Physics.turn(179, true), EXACT);
	}

	@Test
	void rotationBuildsUpAStepAtATimeAndCoastsDownWhenLessIsAsked() {
		assertEquals(2, Physics.spin(0, 18, 1), EXACT);
		assertEquals(18, Physics.spin(17, 18, 1), EXACT);
		assertEquals(3, Physics.spin(5, -18, 1), EXACT);
		assertEquals(10.8F, Physics.spin(18, 0, 1), EXACT);
		// Half stick asks for half the rate, and what there is beyond that goes as it would with the stick let go.
		assertEquals(14.4F, Physics.spin(18, 9, 1), EXACT);
		assertEquals(-14.4F, Physics.spin(-18, -9, 1), EXACT);
		// Set to turn faster, it builds up as much faster, and coasts down as it did.
		assertEquals(5, Physics.spin(0, 45, 2.5F), EXACT);
		assertEquals(27, Physics.spin(45, 0, 2.5F), EXACT);
	}

	@Test
	void theFastestTurningIsReachedInTheSameTimeHoweverFastItIsSetToBe() {
		for (int degrees : new int[] {60, 504, 1440}) {
			RiderState state = new RiderState();
			state.airRateScale = degrees / Physics.AIR_RATE;
			state.weight = 1;
			for (int tick = 0; tick < 12; tick++) Physics.turnInAir(state, 0, true);
			assertTrue(state.spin < degrees / 20F - EXACT);
			Physics.turnInAir(state, 0, true);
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
		Attitude.rotateBody(attitude, pitch, 0, 0);
		Attitude.rotateBody(attitude, 0, roll, 0);
		return Attitude.tilt(attitude);
	}

	@Test
	void spinsAreCountedInHalfTurnsWithALittleForgivenAtTheEnd() {
		assertEquals(0, Physics.spun(0));
		assertEquals(0, Physics.spun(134));
		assertEquals(180, Physics.spun(135));
		assertEquals(-180, Physics.spun(-140));
		assertEquals(180, Physics.spun(314));
		assertEquals(360, Physics.spun(320));
		assertEquals(-720, Physics.spun(-700));
	}

	@Test
	void attitudePayloadSaysWhichWayAboutABoardIsRiddenAndOneFromBeforeThereWereBoardsIsStillRead() {
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			Quaternionf attitude = Attitude.upright(-40);
			for (boolean switched : new boolean[] {true, false}) {
				AttitudePayload.CODEC.encode(buffer, new AttitudePayload(7, attitude, switched));
				AttitudePayload decoded = AttitudePayload.CODEC.decode(buffer);
				assertEquals(switched, decoded.switched());
				assertEquals(0, Attitude.difference(attitude, decoded.rotation()), EXACT);
				assertEquals(0, buffer.readableBytes());
			}
			assertFalse(new AttitudePayload(7, attitude).switched());
			buffer.writeVarInt(7);
			buffer.writeFloat(attitude.x).writeFloat(attitude.y).writeFloat(attitude.z).writeFloat(attitude.w);
			AttitudePayload old = AttitudePayload.CODEC.decode(buffer);
			assertEquals(7, old.skier());
			assertFalse(old.switched());
			assertEquals(0, Attitude.difference(attitude, old.rotation()), EXACT);
			assertEquals(0, buffer.readableBytes());
		} finally {
			buffer.release();
		}
	}

	@Test
	void attitudePayloadCarriesTheWholeRotation() {
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			Quaternionf attitude = Attitude.upright(123);
			Attitude.rotateBody(attitude, -52.5F, 93.25F, 47);
			AttitudePayload.CODEC.encode(buffer, new AttitudePayload(7, attitude));
			AttitudePayload decoded = AttitudePayload.CODEC.decode(buffer);
			assertEquals(7, decoded.skier());
			assertEquals(attitude.x, decoded.x());
			assertEquals(attitude.y, decoded.y());
			assertEquals(attitude.z, decoded.z());
			assertEquals(attitude.w, decoded.w());
			assertEquals(0, Attitude.difference(attitude, decoded.rotation()), EXACT);
			assertEquals(0, buffer.readableBytes());
		} finally {
			buffer.release();
		}
	}

	@Test
	void landingUsesAttitudeRatherThanTravelCounters() {
		RiderState state = new RiderState();
		state.flip = 720;
		state.wheel = -360;
		state.twist = 540;
		state.askew = -60;
		state.attitude.set(Attitude.upright(97));
		Physics.land(state);
		assertFalse(state.crashed);
		assertEquals(2, state.landed);
		assertEquals(-1, state.rolled);
		assertEquals(540, state.spun);
		assertEquals(-1, state.corked);
		assertEquals(0, state.flip);
		assertEquals(0, state.wheel);
		assertEquals(0, state.twist);

		RiderState tilted = new RiderState();
		Attitude.rotateBody(tilted.attitude, 0, 56, 0);
		Physics.land(tilted);
		assertTrue(tilted.crashed);
		assertEquals(0, tilted.landed);
	}

	@Test
	void twoHalfFlipsCanLandUprightWithoutBeingCountedAsTwoFullFlips() {
		RiderState state = new RiderState();
		Attitude.rotateBody(state.attitude, 180, 0, 0);
		Attitude.rotateBody(state.attitude, 0, 180, 0);
		state.flip = state.wheel = 180;
		Physics.land(state);
		assertFalse(state.crashed);
		assertEquals(0, state.landed);
		assertEquals(0, state.rolled);
		assertEquals(180, Math.abs(Attitude.heading(state.attitude, 0)), 0.01F);
	}

	@Test
	void fullFlipsAllowASmallLandingShortfallButNotHalfATurn() {
		assertEquals(0, Physics.flipped(180));
		assertEquals(0, Physics.flipped(280));
		assertEquals(1, Physics.flipped(320));
		assertEquals(-1, Physics.flipped(-320));
		assertEquals(2, Physics.flipped(720));
	}

	@Test
	void bodyYawPreservesTheLandingTiltOfASkierAlreadyLeaningOver() {
		for (float tilt : new float[] {50, 60}) {
			RiderState state = new RiderState();
			Attitude.rotateBody(state.attitude, 0, tilt, 0);
			state.yaw = 1;
			for (int i = 0; i < 30; i++) Physics.turnInAir(state, 0, false);
			assertEquals(tilt, Attitude.tilt(state.attitude), 0.01F);
			Physics.land(state);
			assertEquals(tilt > 55, state.crashed);
		}
	}

	@Test
	void aJumpMeantToTurnOverLeavesTheGroundTurningAsFarAsItWasGoneDownFor() {
		RiderState state = new RiderState();
		state.gather = 1;
		state.readyWeight = -1;
		state.readySide = 0.5F;
		state.readyYaw = 1;
		Physics.throwOver(state, false);
		assertEquals(-10.8F, state.spin, EXACT);
		assertEquals(5.4F, state.wheeling, EXACT);
		assertEquals(10.2F, state.yawing, EXACT);
		// The air goes on from there, and not from nothing, for one whose weight is thrown as they meant.
		state.weight = -1;
		Physics.turnInAir(state, 0, false);
		assertEquals(-12.8F, state.spin, EXACT);
		// Half way down for it, half as much; and tucked, and set to turn faster, as much more as the air gives for that.
		state = new RiderState();
		state.gather = 0.5;
		state.readyYaw = 1;
		state.airRateScale = 2;
		Physics.throwOver(state, true);
		assertEquals(0.6F * 0.5F * 17 * 1.4F * 2, state.yawing, EXACT);
		// Where the weight is thrown is not by itself what a jump was meant for: that is said apart from it.
		state = new RiderState();
		state.gather = 1;
		state.weight = state.side = state.yaw = 1;
		Physics.throwOver(state, false);
		assertEquals(0, state.spin, EXACT);
		assertEquals(0, state.wheeling, EXACT);
		assertEquals(0, state.yawing, EXACT);
		// One who turns faster than that already is not slowed by it.
		state.readyYaw = 1;
		state.yawing = 15;
		Physics.throwOver(state, false);
		assertEquals(15, state.yawing, EXACT);
	}

	@Test
	void uprightLandingLimitIncludesTheBoundary() {
		for (float tilt : new float[] {54.99F, 55, 55.01F}) {
			RiderState state = new RiderState();
			Attitude.rotateBody(state.attitude, 0, tilt, 0);
			Physics.land(state);
			assertEquals(tilt > 55, state.crashed, "landing at " + tilt + " degrees");
		}
	}
}
