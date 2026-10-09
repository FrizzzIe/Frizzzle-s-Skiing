package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class SkiAttitudeTest {
	private static final float EXACT = 1.0E-4F;

	private static void vector(Vector3f expected, Vector3f actual) {
		assertEquals(expected.x, actual.x, EXACT);
		assertEquals(expected.y, actual.y, EXACT);
		assertEquals(expected.z, actual.z, EXACT);
	}

	private static void rotation(Quaternionf expected, Quaternionf actual) {
		assertEquals(0, SkiAttitude.difference(expected, actual), 0.01F);
	}

	@Test
	void positiveSticksKeepTheirPreviousDirectionsWhenUpright() {
		Quaternionf pitch = new Quaternionf(), roll = new Quaternionf(), yaw = new Quaternionf();
		SkiAttitude.rotateBody(pitch, 90, 0, 0);
		SkiAttitude.rotateBody(roll, 0, 90, 0);
		SkiAttitude.rotateBody(yaw, 0, 0, 90);
		vector(new Vector3f(0, 0, 1), pitch.transform(new Vector3f(0, 1, 0)));
		vector(new Vector3f(-1, 0, 0), roll.transform(new Vector3f(0, 1, 0)));
		vector(new Vector3f(-1, 0, 0), yaw.transform(new Vector3f(0, 0, 1)));
	}

	@Test
	void yawAlwaysKeepsTheCurrentBodyUpAxisFixed() {
		for (int heading : new int[] {0, 73, -179}) {
			for (int pitch : new int[] {0, 45, 90, 180}) {
				for (int roll : new int[] {0, 45, 90, 180}) {
					Quaternionf attitude = SkiAttitude.upright(heading);
					SkiAttitude.rotateBody(attitude, pitch, 0, 0);
					SkiAttitude.rotateBody(attitude, 0, roll, 0);
					Vector3f up = attitude.transform(new Vector3f(0, 1, 0));
					SkiAttitude.rotateBody(attitude, 0, 0, 67);
					vector(up, attitude.transform(new Vector3f(0, 1, 0)));
				}
			}
		}
	}

	@Test
	void pitchAndYawRemainDistinctAfterARightAngleRoll() {
		Quaternionf start = new Quaternionf();
		SkiAttitude.rotateBody(start, 0, 90, 0);
		Quaternionf pitch = new Quaternionf(start), yaw = new Quaternionf(start);
		SkiAttitude.rotateBody(pitch, 90, 0, 0);
		SkiAttitude.rotateBody(yaw, 0, 0, 90);
		vector(new Vector3f(1, 0, 0), pitch.transform(new Vector3f(0, 0, 1)));
		vector(new Vector3f(0, -1, 0), yaw.transform(new Vector3f(0, 0, 1)));
	}

	@Test
	void yawAndRollRemainDistinctAtTheOldGimbalLock() {
		Quaternionf start = new Quaternionf();
		SkiAttitude.rotateBody(start, 90, 0, 0);
		Quaternionf yaw = new Quaternionf(start), roll = new Quaternionf(start);
		SkiAttitude.rotateBody(yaw, 0, 0, 90);
		SkiAttitude.rotateBody(roll, 0, 90, 0);
		vector(new Vector3f(0, 0, 1), yaw.transform(new Vector3f(0, 1, 0)));
		vector(new Vector3f(-1, 0, 0), roll.transform(new Vector3f(0, 1, 0)));
	}

	@Test
	void simultaneousSticksFollowTheCombinedAngularVelocity() {
		Quaternionf attitude = SkiAttitude.upright(71);
		Vector3f up = new Vector3f(0, 1, 0), axis = new Vector3f(10, -20, 30).normalize();
		double angle = Math.sqrt(10 * 10 + 20 * 20 + 30 * 30) * Math.PI / 180;
		// Rodrigues' formula gives an independent vector reference for the combined body-axis rotation.
		Vector3f expected = new Vector3f(up).mul((float) Math.cos(angle))
				.add(new Vector3f(axis).cross(up).mul((float) Math.sin(angle)))
				.add(new Vector3f(axis).mul(axis.dot(up) * (float) (1 - Math.cos(angle))));
		attitude.transform(expected);
		SkiAttitude.rotateBody(attitude, 10, 30, 20);
		vector(expected, attitude.transform(new Vector3f(0, 1, 0)));
	}

	@Test
	void constantBodyRatesDoNotDependOnSubdividingTheTick() {
		Quaternionf whole = SkiAttitude.upright(-133), split = new Quaternionf(whole);
		SkiAttitude.rotateBody(whole, 12, -9, 17);
		for (int i = 0; i < 20; i++) {
			SkiAttitude.rotateBody(split, 12 / 20F, -9 / 20F, 17 / 20F);
		}
		rotation(whole, split);
	}

	@Test
	void mouseYawStaysInWorldCoordinatesAndCountersResolveOntoBodyAxes() {
		SkiState state = new SkiState();
		SkiAttitude.rotateBody(state.attitude, 0, 90, 0);
		Quaternionf expected = new Quaternionf(state.attitude);
		SkiAttitude.rotateWorld(expected, 10);
		SkiPhysics.turnInAir(state, 10, false);
		rotation(expected, state.attitude);
		assertEquals(90, SkiAttitude.tilt(state.attitude), 0.01F);
		assertEquals(-10, state.flip, EXACT);
		assertEquals(0, state.wheel, EXACT);
		assertEquals(0, state.twist, EXACT);
	}

	@Test
	void allBodyRatesBuildUpAndCoastAndAreCountedSeparately() {
		SkiState state = new SkiState();
		state.weight = state.side = state.yaw = 1;
		SkiPhysics.turnInAir(state, 0, false);
		assertEquals(2, state.spin, EXACT);
		assertEquals(2, state.wheeling, EXACT);
		assertEquals(2, state.yawing, EXACT);
		assertEquals(2, state.flip, EXACT);
		assertEquals(2, state.wheel, EXACT);
		assertEquals(2, state.twist, EXACT);
		for (int i = 0; i < 10; i++) SkiPhysics.turnInAir(state, 0, false);
		assertEquals(18, state.spin, EXACT);
		assertEquals(18, state.wheeling, EXACT);
		assertEquals(17, state.yawing, EXACT);
		state.weight = state.side = state.yaw = 0;
		SkiPhysics.turnInAir(state, 0, false);
		assertEquals(10.8F, state.spin, EXACT);
		assertEquals(10.8F, state.wheeling, EXACT);
		assertEquals(10.2F, state.yawing, EXACT);
	}

	@Test
	void defaultTuckRotationBonusStaysAtOneHundredAndFortyPercent() {
		SkiState state = new SkiState();
		state.weight = state.side = state.yaw = 1;
		for (int tick = 0; tick < 30; tick++) SkiPhysics.turnInAir(state, 0, true);
		assertEquals(18 * 1.4F, state.spin, EXACT);
		assertEquals(18 * 1.4F, state.wheeling, EXACT);
		assertEquals(17 * 1.4F, state.yawing, EXACT);
	}

	@Test
	void configuredMaximumCapsAllBodyAxesIncludingTucksAndLiveReductions() {
		for (int degrees : new int[] {60, 504, 1440}) {
			for (boolean tucked : new boolean[] {false, true}) {
				SkiState state = new SkiState();
				state.airRateScale = degrees / SkiPhysics.AIR_RATE;
				state.weight = state.side = state.yaw = 1;
				for (int tick = 0; tick < 80; tick++) SkiPhysics.turnInAir(state, 0, tucked);
				assertTrue(state.spin <= degrees / 20F + EXACT);
				assertTrue(state.wheeling <= degrees / 20F + EXACT);
				assertTrue(state.yawing <= degrees / 20F + EXACT);
				assertEquals(degrees / 20F / 1.4F * (tucked ? 1.4F : 1), state.spin, EXACT);
				assertEquals(state.spin, state.wheeling, EXACT);
				assertEquals(state.spin * 17 / 18, state.yawing, EXACT);
				state.airRateScale = 60 / SkiPhysics.AIR_RATE;
				SkiPhysics.turnInAir(state, 0, true);
				assertTrue(state.spin <= 3 + EXACT);
				assertTrue(state.wheeling <= 3 + EXACT);
				assertTrue(state.yawing <= 3 + EXACT);
				assertEquals(1, state.attitude.lengthSquared(), EXACT);
			}
		}
	}

	@Test
	void aLongMixedFlightKeepsAnOrthonormalBodyFrame() {
		SkiState state = new SkiState();
		for (int i = 0; i < 12_000; i++) {
			state.weight = (float) Math.sin(i * 0.17);
			state.side = (float) Math.cos(i * 0.13);
			state.yaw = (float) Math.sin(i * 0.19);
			SkiPhysics.turnInAir(state, i % 7 - 3, i % 100 < 50);
		}
		assertEquals(1, state.attitude.lengthSquared(), EXACT);
		Vector3f x = state.attitude.transform(new Vector3f(1, 0, 0));
		Vector3f y = state.attitude.transform(new Vector3f(0, 1, 0));
		Vector3f z = state.attitude.transform(new Vector3f(0, 0, 1));
		assertEquals(1, x.length(), EXACT);
		assertEquals(1, y.length(), EXACT);
		assertEquals(1, z.length(), EXACT);
		assertEquals(0, x.dot(y), EXACT);
		assertEquals(0, x.dot(z), EXACT);
		assertEquals(0, y.dot(z), EXACT);
	}

	@Test
	void interpolationCrossesFullTurnsWithoutUnwinding() {
		SkiState state = new SkiState();
		SkiAttitude.rotateBody(state.attitude, 350, 0, 0);
		state.rememberAttitude(true);
		SkiAttitude.rotateBody(state.attitude, 20, 0, 0);
		state.flip = 0; // Landing may clear a counter, but it must not change the interpolated attitude.
		state.rememberAttitude(false);
		vector(new Vector3f(0, 1, 0), state.attitude(0.5F).transform(new Vector3f(0, 1, 0)));
		assertEquals(20, SkiAttitude.difference(state.attitude(0), state.attitude(1)), 0.01F);
	}

	@Test
	void oppositeQuaternionSignsDoNotTurnTheBodyDuringInterpolation() {
		SkiState state = new SkiState();
		SkiAttitude.rotateBody(state.attitude, 38, -63, 112);
		state.rememberAttitude(true);
		Quaternionf expected = new Quaternionf(state.attitude);
		state.attitude.mul(-1);
		state.rememberAttitude(false);
		rotation(expected, state.attitude(0.5F));
		state.attitude(1).identity();
		rotation(expected, state.attitude); // Render callers only receive copies.
	}

	@Test
	void cameraAndModelHaveTheSameWorldOrientationAtEveryHeading() {
		Quaternionf attitude = SkiAttitude.upright(91);
		SkiAttitude.rotateBody(attitude, 120, 80, -73);
		for (int heading : new int[] {0, 45, 179, -179, 359, 720}) {
			Quaternionf vanilla = new Quaternionf().rotationY((float) Math.toRadians(180 - heading));
			Quaternionf model = new Quaternionf(vanilla).mul(SkiAttitude.modelRotation(attitude, heading));
			Quaternionf camera = SkiAttitude.viewRotation(attitude, heading).mul(vanilla);
			rotation(model, camera);
			vector(attitude.transform(new Vector3f(0, 1, 0)), model.transform(new Vector3f(0, 1, 0)));
			vector(attitude.transform(new Vector3f(0, 0, 1)), camera.transform(new Vector3f(0, 0, -1)));
		}
	}

	@Test
	void theLevelViewKeepsYawWorkingWhileOmittingBodyTilt() {
		SkiState state = new SkiState();
		SkiAttitude.rotateBody(state.attitude, 90, 40, 0);
		state.yaw = 1;
		for (int i = 0; i < 10; i++) SkiPhysics.turnInAir(state, 0, false);
		state.rememberAttitude(true);
		vector(new Vector3f(0, 1, 0), state.viewRotation(1, true).transform(new Vector3f(0, 1, 0)));
		assertTrue(SkiAttitude.difference(new Quaternionf(), state.viewRotation(1, true)) > 90);
	}

	@Test
	void projectedHeadingUnwrapsAndRemainsDefinedWhenForwardIsVertical() {
		assertEquals(361, SkiAttitude.heading(SkiAttitude.upright(1), 359), 0.01F);
		Quaternionf vertical = SkiAttitude.upright(73);
		SkiAttitude.rotateBody(vertical, 90, 0, 0);
		assertEquals(73, SkiAttitude.heading(vertical, 73), EXACT);
	}

	@Test
	void incomingAttitudesAreFiniteAndNormalized() {
		rotation(new Quaternionf(), new SkiAttitudePayload(1, Float.NaN, 0, 0, 1, false).rotation());
		rotation(new Quaternionf(), new SkiAttitudePayload(1, 0, Float.POSITIVE_INFINITY, 0, 1, false).rotation());
		rotation(new Quaternionf(), new SkiAttitudePayload(1, 0, 0, 0, 0, false).rotation());
		Quaternionf large = new SkiAttitudePayload(1, Float.MAX_VALUE, -Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, false).rotation();
		assertEquals(1, large.lengthSquared(), EXACT);
		assertTrue(Float.isFinite(SkiAttitude.tilt(large)));
		Quaternionf expected = SkiAttitude.upright(47);
		rotation(expected, new SkiAttitudePayload(1, new Quaternionf(expected).mul(3)).rotation());
	}

	@Test
	void theTurningSeenBetweenTwoAttitudesIsWhatWasPutIntoTheBodyAxes() {
		for (int heading : new int[] {0, 73, -179}) {
			for (int tipped : new int[] {0, 40, 100, 180}) {
				Quaternionf from = SkiAttitude.upright(heading);
				SkiAttitude.rotateBody(from, tipped, tipped / 2F, 0);
				Quaternionf to = new Quaternionf(from);
				SkiAttitude.rotateBody(to, 7, -5, 11);
				Vector3f turned = SkiAttitude.turned(from, to, new Vector3f());
				assertEquals(7, turned.x, 0.01F);
				assertEquals(-5, turned.y, 0.01F);
				assertEquals(11, turned.z, 0.01F);
				// The same rotation written with the other sign is the same turning, and not most of a turn the other way.
				Vector3f other = SkiAttitude.turned(from, new Quaternionf(to).mul(-1), new Vector3f());
				assertEquals(0, turned.distance(other), 0.01F);
				vector(new Vector3f(), SkiAttitude.turned(from, from, new Vector3f(1, 2, 3)));
			}
		}
	}

	@Test
	void eachBodyAxisIsSeenToTurnByItselfAndAsFastAsTheFastestStick() {
		Quaternionf from = SkiAttitude.upright(31);
		SkiAttitude.rotateBody(from, 65, 20, -140);
		float[][] sticks = {{25, 0, 0}, {0, -25, 0}, {0, 0, 25}};
		for (float[] stick : sticks) {
			Quaternionf to = new Quaternionf(from);
			SkiAttitude.rotateBody(to, stick[0], stick[1], stick[2]);
			Vector3f turned = SkiAttitude.turned(from, to, new Vector3f());
			assertEquals(stick[0], turned.x, 0.01F);
			assertEquals(stick[1], turned.y, 0.01F);
			assertEquals(stick[2], turned.z, 0.01F);
		}
	}

	@Test
	void aBodyIsSeenToLeanTheWayThatItWasTurnedOver() {
		for (int heading : new int[] {0, 50, -120}) {
			Quaternionf right = SkiAttitude.upright(heading), ahead = SkiAttitude.upright(heading), round = SkiAttitude.upright(heading);
			SkiAttitude.rotateBody(right, 0, 30, 0);
			SkiAttitude.rotateBody(ahead, 20, 0, 0);
			SkiAttitude.rotateBody(round, 0, 0, 80);
			Vector3f lean = SkiAttitude.lean(right, new Vector3f());
			assertEquals(30, lean.x, 0.01F);
			assertEquals(0, lean.y, 0.01F);
			lean = SkiAttitude.lean(ahead, new Vector3f());
			assertEquals(0, lean.x, 0.01F);
			assertEquals(20, lean.y, 0.01F);
			vector(new Vector3f(), SkiAttitude.lean(round, new Vector3f()));
			SkiAttitude.rotateBody(ahead, -45, 0, 0);
			assertEquals(-25, SkiAttitude.lean(ahead, new Vector3f()).y, 0.01F);
		}
	}
}
