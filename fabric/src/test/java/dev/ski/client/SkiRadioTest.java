package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.SkiGrab;
import dev.ski.SkiState;
import net.minecraft.client.player.Input;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

class SkiRadioTest {
	private static final float EXACT = 1.0E-5F;

	@Test
	void scalesAChannelToItsCalibratedTravelAndClampsBeyondIt() {
		assertEquals(0, SkiRadio.scaled(0, -1, 1), EXACT);
		assertEquals(0, SkiRadio.scaled(0.5F, 0, 1), EXACT);
		assertEquals(-1, SkiRadio.scaled(-0.8F, -0.8F, 0.9F), EXACT);
		assertEquals(1, SkiRadio.scaled(2, -1, 1), EXACT);
		assertEquals(0, SkiRadio.scaled(0.3F, 1, 1), EXACT);
	}

	@Test
	void centredStickIsSilentInTheDeadbandAndReachesFullDeflection() {
		assertEquals(0, SkiRadio.centred(0.04F, 0.05F, 0.3F), EXACT);
		assertEquals(0, SkiRadio.centred(-0.05F, 0.05F, 0.3F), EXACT);
		assertEquals(1, SkiRadio.centred(1, 0.05F, 0.3F), EXACT);
		assertEquals(-1, SkiRadio.centred(-1, 0.3F, 1), EXACT);
		assertEquals(0.5F, SkiRadio.centred(0.5F, 0, 0), EXACT);
		assertEquals(0.125F, SkiRadio.centred(0.5F, 0, 1), EXACT);
	}

	@Test
	void centredStickIsOddAndNeverGoesBackwardsAsItIsPushed() {
		float last = 0;
		for (int i = 0; i <= 100; i++) {
			float at = SkiRadio.centred(i / 100F, 0.1F, 0.6F);
			assertTrue(at >= last, "fell back at " + i);
			assertEquals(-at, SkiRadio.centred(-i / 100F, 0.1F, 0.6F), EXACT);
			last = at;
		}
	}

	@Test
	void groundTurnAddsCarveAndPivotButNeverOutrunsTheSkis() {
		assertEquals(6, SkiRadio.turning(false, 1, 0, 6), EXACT);
		assertEquals(-3, SkiRadio.turning(false, -0.5F, 0, 6), EXACT);
		assertEquals(10, SkiRadio.turning(false, 1, 1, 6), EXACT);
		assertEquals(-10, SkiRadio.turning(false, -1, -1, 10), EXACT);
	}

	@Test
	void maximumGroundTurnIsFiveHundredDegreesPerSecond() {
		assertEquals(500, SkiRadio.turning(false, 1, 0, SkiConfig.TURN_MOST) * 20, EXACT);
		assertEquals(-500, SkiRadio.turning(false, -1, 0, SkiConfig.TURN_MOST) * 20, EXACT);
		assertEquals(500, SkiRadio.turning(false, 1, 1, SkiConfig.TURN_MOST) * 20, EXACT);
	}

	@Test
	void airSticksNeverFeedTheWorldYawPath() {
		assertEquals(0, SkiRadio.turning(true, 1, 0, 6), EXACT);
		assertEquals(0, SkiRadio.turning(true, 1, 1, 6), EXACT);
		assertEquals(0, SkiRadio.turning(true, 0, -1, 10), EXACT);
	}

	@Test
	void sweepingThrottleInFlightCannotCommandAFlip() {
		for (int i = -20; i <= 20; i++) {
			SkiState state = new SkiState();
			SkiRadio.flight(state, new float[] {0, 0, 0, i / 20F}, new int[] {0, 2, 3, 1});
			assertEquals(0, state.weight, EXACT);
			assertEquals(0, state.side, EXACT);
			assertEquals(0, state.yaw, EXACT);
		}
	}

	@Test
	void throttleCannotFlipTheSkierEvenWhenAlsoBoundAsPitch() {
		for (int i = -20; i <= 20; i++) {
			SkiState state = new SkiState();
			float throttle = i / 20F;
			SkiRadio.flight(state, new float[] {0.4F, throttle, -0.6F, throttle}, new int[] {0, 1, 3, 1});
			assertEquals(0, state.weight, EXACT);
			assertEquals(0.4F, state.side, EXACT);
			assertEquals(-0.6F, state.yaw, EXACT);
		}
	}

	@Test
	void separatePitchStillCommandsFrontAndBackFlipsAtEveryThrottlePosition() {
		for (float throttle : new float[] {-1, 0, 1}) {
			for (float pitch : new float[] {-1, -0.5F, 0, 0.5F, 1}) {
				SkiState state = new SkiState();
				SkiRadio.flight(state, new float[] {0, pitch, 0, throttle}, new int[] {0, 2, 3, 1});
				assertEquals(pitch, state.weight, EXACT);
			}
		}
		SkiState keyboard = new SkiState();
		keyboard.weight = -1;
		SkiRadio.flight(keyboard, new float[] {0, 1, 0, 1}, new int[] {0, 1, 3, 1});
		assertEquals(-1, keyboard.weight, EXACT);
	}

	@Test
	void leftThrottleAcceleratesAndBrakesButNeverChargesAJump() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiState state = new SkiState();
		for (float throttle : new float[] {0, 0.5F, 1, 0, -0.5F, -1, 1, -1}) {
			Input input = new Input();
			controls.apply(state, input, new float[] {0, 0, 0, throttle}, new int[] {0, 2, 3, 1});
			assertEquals(throttle, input.forwardImpulse, EXACT);
			if (throttle < 0) assertEquals(-throttle, state.plough, EXACT);
			assertFalse(input.jumping);
			assertEquals(0, state.weight, EXACT);
		}
	}

	@Test
	void rightPitchChargesAndReleasesAGroundJumpWithoutAcceleratingOrBraking() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiState state = new SkiState();
		for (float pitch : new float[] {-1, -1, -0.5F}) {
			Input input = new Input();
			controls.apply(state, input, new float[] {0, pitch, 0, 0}, new int[] {0, 2, 3, 1});
			assertTrue(input.jumping);
			assertFalse(input.shiftKeyDown);
			assertEquals(0, input.forwardImpulse, EXACT);
		}
		for (float pitch : new float[] {0, 1}) {
			Input input = new Input();
			controls.apply(state, input, new float[] {0, pitch, 0, 0}, new int[] {0, 2, 3, 1});
			assertFalse(input.jumping); // The physics releases the charged jump on this tick.
			assertFalse(input.shiftKeyDown);
			assertEquals(0, input.forwardImpulse, EXACT);
		}
	}

	@Test
	void highThrottleAutomaticallyTucksWithHysteresisWithoutJumping() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiState state = new SkiState();
		float[] throttle = {0, 0.5F, 1, 0.5F, 0.3F, -1};
		boolean[] tucked = {false, false, true, true, false, false};
		for (int i = 0; i < throttle.length; i++) {
			Input input = new Input();
			controls.apply(state, input, new float[] {0, 0, 0, throttle[i]}, new int[] {0, 2, 3, 1});
			assertEquals(tucked[i], input.shiftKeyDown);
			assertFalse(input.jumping);
			assertTrue(state.radioControlled);
		}
	}

	@Test
	void flightUsesRightPitchAfterTheGracePeriodAndNeverUsesThrottleForFlipsOrJumps() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiState state = new SkiState();
		state.airborne = true;
		for (int tick = 1; tick <= 20; tick++) {
			state.weight = 0; // The client reads fresh keyboard input each tick.
			Input input = new Input();
			float throttle = tick % 2 == 0 ? 1 : -1;
			controls.apply(state, input, new float[] {0, -0.5F, 0, throttle}, new int[] {0, 2, 3, 1});
			assertEquals(tick <= 4 ? 0 : -0.5F, state.weight, EXACT);
			assertFalse(input.jumping);
			assertEquals(0, input.forwardImpulse, EXACT);
			assertEquals(throttle > 0, input.shiftKeyDown);
		}
	}

	@Test
	void takingOffAndDisconnectingCannotLeaveAJumpChargedByTheRadio() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiState state = new SkiState();
		Input ground = new Input();
		controls.apply(state, ground, new float[] {0, -1, 0, 0}, new int[] {0, 2, 3, 1});
		assertTrue(ground.jumping);
		state.airborne = true;
		Input air = new Input();
		controls.apply(state, air, new float[] {0, -1, 0, 0}, new int[] {0, 2, 3, 1});
		assertFalse(air.jumping);
		state.airborne = false;
		Input landed = new Input();
		controls.apply(state, landed, new float[] {0, -0.5F, 0, 0}, new int[] {0, 2, 3, 1});
		assertFalse(landed.jumping);
		controls.apply(state, new Input(), new float[] {0, -1, 0, 1}, new int[] {0, 2, 3, 1});
		controls.reset();
		Input reconnected = new Input();
		controls.apply(state, reconnected, new float[] {0, -0.5F, 0, 0.5F}, new int[] {0, 2, 3, 1});
		assertFalse(reconnected.jumping);
		assertFalse(reconnected.shiftKeyDown);
	}

	@Test
	void keyboardMovementCrouchAndJumpKeepPriority() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiState state = new SkiState();
		Input input = new Input();
		input.forwardImpulse = -1;
		input.jumping = input.shiftKeyDown = true;
		controls.apply(state, input, new float[] {0, 0, 0, 1}, new int[] {0, 2, 3, 1});
		assertEquals(-1, input.forwardImpulse, EXACT);
		assertTrue(input.jumping);
		assertTrue(input.shiftKeyDown);
		assertEquals(1, state.plough, EXACT);
	}

	@Test
	void aBoundJumpHoldsAndReleasesIndependentlyOfPitchAndThrottle() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiState state = new SkiState();
		for (boolean down : new boolean[] {false, true, true, false}) {
			Input input = new Input();
			controls.apply(state, input, new float[] {0, -1, 0, 1}, new int[] {0, 2, 3, 1}, true, down);
			assertEquals(down, input.jumping);
			assertEquals(1, input.forwardImpulse);
			assertTrue(input.shiftKeyDown);
		}
		state.airborne = true;
		for (int tick = 0; tick < 6; tick++) {
			state.weight = 0;
			controls.apply(state, new Input(), new float[] {0, -1, 0, 0}, new int[] {0, 2, 3, 1}, true, false);
		}
		assertEquals(-1, state.weight);
		Input keyboard = new Input();
		keyboard.jumping = true;
		controls.apply(state, keyboard, new float[] {0, 0, 0, 0}, new int[] {0, 2, 3, 1}, true, false);
		assertTrue(keyboard.jumping);
	}

	@Test
	void withoutGraceTheSticksFlyFromTheFirstTickOffTheGround() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		controls.graced = false;
		SkiState state = new SkiState();
		controls.apply(state, new Input(), new float[] {0.5F, 0, 0, 0}, new int[] {0, 2, 3, 1});
		assertFalse(controls.flying);
		assertEquals(0, state.side, EXACT);
		state.airborne = true;
		controls.apply(state, new Input(), new float[] {0.5F, 1, -1, 0}, new int[] {0, 2, 3, 1});
		assertTrue(controls.flying);
		assertEquals(1, state.weight, EXACT);
		assertEquals(0.5F, state.side, EXACT);
		assertEquals(-1, state.yaw, EXACT);
	}

	@Test
	void aBoundJumpLeavesTheRightStickAloneWhileHeldAndHandsItToTheFlightOnRelease() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiState state = new SkiState();
		float[] sticks = {-1, 1, 0, 0};
		int[] channels = {0, 2, 3, 1};
		controls.apply(state, new Input(), sticks, channels, true, false);
		assertFalse(controls.held);
		for (int tick = 0; tick < 8; tick++) {
			controls.apply(state, new Input(), sticks, channels, true, true);
			assertTrue(controls.held);
			assertFalse(controls.flying);
			assertEquals(0, state.weight, EXACT);
			assertEquals(0, state.side, EXACT);
		}
		// Let go, the physics makes the jump in this same tick, and has the sticks to make it with.
		controls.apply(state, new Input(), sticks, channels, true, false);
		assertFalse(controls.held);
		assertTrue(controls.flying);
		assertEquals(1, state.weight, EXACT);
		assertEquals(-1, state.side, EXACT);
		state.airborne = true;
		for (int tick = 0; tick < 6; tick++) {
			state.weight = state.side = 0;
			controls.apply(state, new Input(), sticks, channels, true, false);
			assertTrue(controls.flying, "grace was given at tick " + tick);
			assertEquals(1, state.weight, EXACT);
			assertEquals(-1, state.side, EXACT);
		}
		state.airborne = false;
		controls.apply(state, new Input(), sticks, channels, true, false);
		assertFalse(controls.flying);
	}

	@Test
	void whatTheSticksAreSetToForAHeldJumpIsWhatTheSkierMeansToTurnOverIntoOffIt() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiState state = new SkiState();
		float[] sticks = {-1, 1, 0.5F, 0};
		int[] channels = {0, 2, 3, 1};
		controls.apply(state, new Input(), sticks, channels, true, false);
		assertEquals(0, state.readyWeight, EXACT);
		assertEquals(0, state.readySide, EXACT);
		assertEquals(0, state.readyYaw, EXACT);
		// Held, and then let go, which is the tick that the jump is made in. Each tick begins with nothing meant.
		for (int tick = 0; tick <= 8; tick++) {
			state.readyWeight = state.readySide = state.readyYaw = 0;
			controls.apply(state, new Input(), sticks, channels, true, tick < 8);
			assertEquals(1, state.readyWeight, EXACT);
			assertEquals(-1, state.readySide, EXACT);
			assertEquals(0.5F, state.readyYaw, EXACT);
		}
		state.airborne = true;
		state.readyWeight = state.readySide = state.readyYaw = 0;
		controls.apply(state, new Input(), sticks, channels, true, false);
		assertEquals(0, state.readyWeight, EXACT);
		assertEquals(0, state.readySide, EXACT);
		assertEquals(0, state.readyYaw, EXACT);
		// A jump made with the pitch stick has no stick to spare to mean anything with.
		controls = new SkiRadio.Controls();
		state = new SkiState();
		for (int tick = 0; tick <= 8; tick++) {
			controls.apply(state, new Input(), new float[] {-1, tick < 8 ? -1 : 0, 0.5F, 0}, channels);
			assertEquals(0, state.readyWeight, EXACT);
			assertEquals(0, state.readySide, EXACT);
			assertEquals(0, state.readyYaw, EXACT);
		}
	}

	@Test
	void aKeyThatThrowsTheWeightIsWhatAJumpIsMeantForAndTheSticksSayOnlyTheRest() {
		SkiState state = new SkiState();
		SkiClient.lean(state, -1, 1);
		assertEquals(-1, state.weight, EXACT);
		assertEquals(1, state.side, EXACT);
		assertEquals(-1, state.readyWeight, EXACT);
		assertEquals(1, state.readySide, EXACT);
		assertEquals(0, state.readyYaw, EXACT);
		// Let go, a key means nothing any more, and nothing is left of what the sticks said a tick ago.
		state.yaw = state.readyYaw = 1;
		SkiClient.lean(state, 0, 0);
		assertEquals(0, state.weight, EXACT);
		assertEquals(0, state.side, EXACT);
		assertEquals(0, state.yaw, EXACT);
		assertEquals(0, state.readyWeight, EXACT);
		assertEquals(0, state.readySide, EXACT);
		assertEquals(0, state.readyYaw, EXACT);
		// With a jump held on a radio as well, the key has its say and the sticks have theirs where it has none.
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiClient.lean(state, -1, 0);
		controls.apply(state, new Input(), new float[] {-1, 1, 0.5F, 0}, new int[] {0, 2, 3, 1}, true, true);
		assertEquals(-1, state.readyWeight, EXACT);
		assertEquals(-1, state.readySide, EXACT);
		assertEquals(0.5F, state.readyYaw, EXACT);
	}

	@Test
	void aJumpLetGoThatIsNotMadeDoesNotLeaveTheSticksFlyingOnTheGround() {
		SkiRadio.Controls controls = new SkiRadio.Controls();
		SkiState state = new SkiState();
		int[] channels = {0, 2, 3, 1};
		controls.apply(state, new Input(), new float[4], channels, true, true);
		controls.apply(state, new Input(), new float[4], channels, true, false);
		assertTrue(controls.flying);
		controls.apply(state, new Input(), new float[4], channels, true, false);
		assertFalse(controls.flying);
		// A bump is still a bump for one who holds a jump over it, and did not make one.
		state.airborne = true;
		for (int tick = 1; tick <= 6; tick++) {
			controls.apply(state, new Input(), new float[4], channels, true, true);
			assertEquals(tick > 4, controls.flying);
			assertEquals(tick <= 4, controls.held);
		}
	}

	@Test
	void pitchLooksUpAndDownOnlyWhereItHasNothingElseToDo() {
		assertEquals(5, SkiRadio.nodding(false, 1), EXACT);
		assertEquals(-2.5F, SkiRadio.nodding(false, -0.5F), EXACT);
		assertEquals(0, SkiRadio.nodding(false, 0), EXACT);
		assertEquals(0, SkiRadio.nodding(true, 1), EXACT);
		assertEquals(0, SkiRadio.nodding(true, -1), EXACT);
	}

	@Test
	void jumpCaptureWaitsForAnAlreadyHeldButtonToBeReleasedAndPressedAgain() {
		SkiRadio.JumpCapture capture = new SkiRadio.JumpCapture();
		float[] axes = new float[SkiRadio.CHANNELS];
		boolean[] keys = new boolean[SkiRadio.BUTTONS];
		keys[5] = true;
		capture.begin(axes, keys);
		assertFalse(capture.poll(axes, 8, keys, 8, new int[] {0, 2, 3, 1}));
		keys[5] = false;
		assertFalse(capture.poll(axes, 8, keys, 8, new int[] {0, 2, 3, 1}));
		keys[5] = true;
		assertTrue(capture.poll(axes, 8, keys, 8, new int[] {0, 2, 3, 1}));
		assertEquals(5, capture.button);
		assertEquals(-1, capture.channel);
		assertFalse(capture.waiting);
	}

	@Test
	void jumpCaptureIgnoresMovementSticksAndLearnsASpareMomentarySwitch() {
		SkiRadio.JumpCapture capture = new SkiRadio.JumpCapture();
		float[] axes = new float[SkiRadio.CHANNELS];
		boolean[] keys = new boolean[SkiRadio.BUTTONS];
		axes[7] = 1;
		capture.begin(axes, keys);
		axes[0] = axes[1] = axes[2] = axes[3] = 1;
		assertFalse(capture.poll(axes, 8, keys, 0, new int[] {0, 2, 3, 1}));
		axes[7] = 0;
		assertTrue(capture.poll(axes, 8, keys, 0, new int[] {0, 2, 3, 1}));
		assertEquals(-1, capture.button);
		assertEquals(7, capture.channel);
		assertEquals(1, capture.rest);
		assertEquals(0, capture.active);
		assertTrue(SkiRadio.switchDown(0, capture.rest, capture.active, false));
		assertFalse(SkiRadio.switchDown(1, capture.rest, capture.active, true));
	}

	@Test
	void switchDirectionsAndHysteresisHandleTwoAndThreePositionChannels() {
		for (float[] ends : new float[][] {{-1, 1}, {1, -1}, {0, 1}, {0, -1}, {1, 0}}) {
			float rest = ends[0], active = ends[1];
			assertFalse(SkiRadio.switchDown(rest, rest, active, true));
			assertTrue(SkiRadio.switchDown(active, rest, active, false));
			float middle = (rest + active) / 2;
			assertFalse(SkiRadio.switchDown(middle, rest, active, false));
			assertTrue(SkiRadio.switchDown(middle, rest, active, true));
		}
		assertFalse(SkiRadio.switchDown(Float.NaN, -1, 1, true));
		assertFalse(SkiRadio.switchDown(1, 0, 0, true));
		assertFalse(SkiRadio.spare(1, new int[] {0, 2, 3, 1}));
		assertTrue(SkiRadio.spare(7, new int[] {0, 2, 3, 1}));
	}

	@Test
	void tellsOfTheGrabFirstAndThenHowItCameDown() {
		Component spin = SkiClient.trick(0, 0, 540, 0);
		Component told = SkiClient.landed(spin, SkiGrab.MUTE, SkiState.Landing.CLEAN, 30);
		assertEquals("message.ski.landed.clean", key(told));
		Component both = (Component) ((TranslatableContents) told.getContents()).getArgs()[0];
		assertEquals("message.ski.and", key(both));
		assertEquals("message.ski.grab.mute", key((Component) ((TranslatableContents) both.getContents()).getArgs()[0]));
		assertEquals("message.ski.landed.backseat", key(SkiClient.landed(null, SkiGrab.INDY, SkiState.Landing.BACKSEAT, 5)));
		// Nothing done in the air: an untidy landing is told of after a long flight, and a clean one never.
		assertNull(SkiClient.landed(null, null, SkiState.Landing.CLEAN, 80));
		assertNull(SkiClient.landed(null, null, SkiState.Landing.SKETCHY, 5));
		assertEquals("message.ski.sketchy", key(SkiClient.landed(null, null, SkiState.Landing.SKETCHY, 40)));
		// Down not on the skis: what was done, and nothing of how.
		assertEquals("message.ski.spin", key(SkiClient.landed(spin, null, null, 30)));
	}

	@Test
	void namesWhatWasLanded() {
		assertNull(SkiClient.trick(0, 0, 0, 0));
		assertNull(SkiClient.trick(0, 0, 0, 1));
		assertEquals("message.ski.front_flip", key(SkiClient.trick(2, 0, 0, 1)));
		assertEquals("message.ski.back_flip", key(SkiClient.trick(-1, 0, 0, -1)));
		assertEquals("message.ski.left_flip", key(SkiClient.trick(0, -1, 0, -1)));
		assertEquals("message.ski.spin", key(SkiClient.trick(0, 0, -360, 0)));
		assertEquals("message.ski.spin", key(SkiClient.trick(0, 0, 180, 1)));
		assertEquals("message.ski.misty", key(SkiClient.trick(1, 0, 540, 1)));
		assertEquals("message.ski.times", key(SkiClient.trick(-2, 0, 180, -1)));
		assertEquals("message.ski.bio", key(SkiClient.trick(0, 0, 720, 1)));
		assertEquals("message.ski.cork", key(SkiClient.trick(0, 0, -360, -1)));
		assertEquals("message.ski.and", key(SkiClient.trick(1, 1, 0, 1)));
		assertEquals("message.ski.and", key(SkiClient.trick(0, 1, 360, -1)));
	}

	@Test
	void aBoardIsTurnedRoundFrontsideOrBacksideByWhereTheChestIsAndSwitchByOneWhoRodeItSo() {
		// With the chest to the right, it is turning to the left that has it face down the hill first.
		assertEquals("message.ski.frontside", key(SkiClient.trick(0, 0, -180, 0, 1)));
		assertEquals("message.ski.backside", key(SkiClient.trick(0, 0, 360, 0, 1)));
		for (int spun : new int[] {-540, 180}) {
			Component told = SkiClient.trick(0, 0, spun, 0, -1);
			assertEquals("message.ski.switch", key(told));
			Component turned = (Component) ((TranslatableContents) told.getContents()).getArgs()[0];
			assertEquals(spun > 0 ? "message.ski.frontside" : "message.ski.backside", key(turned));
		}
		assertEquals("message.ski.switch", key(SkiClient.trick(1, 0, 0, 1, -1)));
		assertEquals("message.ski.front_flip", key(SkiClient.trick(1, 0, 0, 1, 1)));
		assertEquals("message.ski.misty", key(SkiClient.trick(1, 0, 540, 1, 1)));
		// Nothing is not made something by having been ridden into switch, and skis are turned round as ever.
		assertNull(SkiClient.trick(0, 0, 0, 0, -1));
		assertEquals("message.ski.spin", key(SkiClient.trick(0, 0, 180, 0, 0)));
	}

	private static String key(Component told) {
		assertNotNull(told);
		return ((TranslatableContents) told.getContents()).getKey();
	}
}
