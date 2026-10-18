package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;

class SkiLandingTest {
	/** Leant back by so many degrees from going along +z, the way that skis face that have not turned. */
	private static Quaternionf back(float degrees) {
		return new Quaternionf().rotationX(-degrees * Mth.DEG_TO_RAD);
	}

	@Test
	void uprightAndEmptyHandedIsCleanAndOverOrHoldingOnIsSketchy() {
		assertEquals(SkiState.Landing.CLEAN, SkiPhysics.landing(new Quaternionf(), 0, 1, false));
		assertEquals(SkiState.Landing.CLEAN, SkiPhysics.landing(back(15), 0, 1, false));
		assertEquals(SkiState.Landing.SKETCHY, SkiPhysics.landing(new Quaternionf(), 0, 1, true));
		// Over to the side, which is not sitting back however far it goes.
		assertEquals(SkiState.Landing.SKETCHY, SkiPhysics.landing(new Quaternionf().rotationZ(40 * Mth.DEG_TO_RAD), 0, 1, false));
	}

	@Test
	void sittingBackIsAgainstTheWayGoneWhicheverWayTheSkisFace() {
		assertEquals(SkiState.Landing.BACKSEAT, SkiPhysics.landing(back(40), 0, 1, false));
		// The same lean, going the other way: over the tips of skis gone backwards, which is not sitting back.
		assertEquals(SkiState.Landing.SKETCHY, SkiPhysics.landing(back(40), 0, -1, false));
		// Coming down standing still, there is nothing to sit back from.
		assertEquals(SkiState.Landing.SKETCHY, SkiPhysics.landing(back(40), 0, 0, false));
	}

	@Test
	void anUntidyLandingShakesTheSkierAndACleanOneDoesNot() {
		SkiState state = new SkiState();
		state.aloft = 30;
		SkiPhysics.land(state, 0, 1);
		assertEquals(SkiState.Landing.CLEAN, state.landing);
		assertEquals(0, state.shaken);
		assertEquals(30, state.flown);

		state = new SkiState();
		state.attitude.set(back(45));
		SkiPhysics.land(state, 0, 1);
		assertFalse(state.crashed);
		assertEquals(SkiState.Landing.BACKSEAT, state.landing);
		assertTrue(Math.abs(state.shaken) >= 0.6F - 1.0E-6F);

		state = new SkiState();
		state.airborne = true;
		SkiPhysics.hold(state, SkiGear.SKIS, true, 0, 0);
		SkiPhysics.land(state, 0, 1);
		assertEquals(SkiState.Landing.SKETCHY, state.landing);
		assertEquals(0.5F, Math.abs(state.shaken), 1.0E-6F);
		assertNull(state.grab);
	}

	@Test
	void aGrabCountsWhenHeldLongEnoughAndTheLongestIsTheOneTold() {
		SkiState state = new SkiState();
		state.airborne = true;
		// Too short to count.
		for (int tick = 0; tick < SkiPhysics.GRABBED - 1; tick++) {
			SkiPhysics.hold(state, SkiGear.SKIS, true, 1, 0);
		}
		assertEquals(SkiGrab.TIP, state.grab);
		SkiPhysics.hold(state, SkiGear.SKIS, false, 0, 0);
		assertNull(state.grab);
		assertNull(state.best);
		// Long enough, and then a longer one of another.
		for (int tick = 0; tick < SkiPhysics.GRABBED; tick++) {
			SkiPhysics.hold(state, SkiGear.SKIS, true, 0, 1);
		}
		SkiPhysics.hold(state, SkiGear.SKIS, false, 0, 0);
		assertEquals(SkiGrab.MUTE, state.best);
		for (int tick = 0; tick < SkiPhysics.GRABBED + 3; tick++) {
			SkiPhysics.hold(state, SkiGear.SKIS, true, 0, 0);
		}
		// Still held as they come down: it counts, being the longest.
		SkiPhysics.land(state, 0, 1);
		assertEquals(SkiGrab.SAFETY, state.grabbed);
		assertNull(state.best);
	}

	@Test
	void theKeysPickTheGrabForEachKindOfGearAndItsNumberComesBack() {
		assertEquals(SkiGrab.SAFETY, SkiGrab.of(SkiGear.SKIS, 0, 0));
		assertEquals(SkiGrab.TAIL, SkiGrab.of(SkiGear.SKIS, -1, 1));
		assertEquals(SkiGrab.JAPAN, SkiGrab.of(SkiGear.SKIS, 0, -1));
		assertEquals(SkiGrab.INDY, SkiGrab.of(SkiGear.BOARD, 0, 0));
		assertEquals(SkiGrab.NOSE, SkiGrab.of(SkiGear.BOARD, 1, 0));
		assertEquals(SkiGrab.MELON, SkiGrab.of(SkiGear.BOARD, 0, 1));
		for (SkiGrab grab : SkiGrab.values()) {
			assertEquals(grab, SkiGrab.of(SkiGrab.code(grab)));
		}
		assertNull(SkiGrab.of(SkiGrab.code(null)));
		assertNull(SkiGrab.of(200));
	}

	@Test
	void theGrabGoesWithTheAttitudeAndOneSentWithoutItHasNone() {
		SkiAttitudePayload sent = new SkiAttitudePayload(7, new Quaternionf(), true, SkiGrab.MELON);
		ByteBuf buffer = Unpooled.buffer();
		SkiAttitudePayload.CODEC.encode(buffer, sent);
		SkiAttitudePayload got = SkiAttitudePayload.CODEC.decode(buffer);
		assertEquals(SkiGrab.code(SkiGrab.MELON), got.grab());
		assertTrue(got.switched());

		// As an older one sends it: the attitude and whether it is switched, and nothing after.
		ByteBuf old = Unpooled.buffer();
		SkiAttitudePayload.CODEC.encode(old, new SkiAttitudePayload(7, 0, 0, 0, 1, true));
		old.writerIndex(old.writerIndex() - 1);
		got = SkiAttitudePayload.CODEC.decode(old);
		assertEquals(0, got.grab());
		assertTrue(got.switched());
	}
}
