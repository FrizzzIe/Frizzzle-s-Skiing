package dev.ski.rider;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.network.AttitudePayload;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;

class LandingTest {
	/** Leant back by so many degrees from going along +z, the way that skis face that have not turned. */
	private static Quaternionf back(float degrees) {
		return new Quaternionf().rotationX(-degrees * Mth.DEG_TO_RAD);
	}

	@Test
	void uprightAndEmptyHandedIsCleanAndOverOrHoldingOnIsSketchy() {
		assertEquals(RiderState.Landing.CLEAN, Physics.landing(new Quaternionf(), 0, 1, false));
		assertEquals(RiderState.Landing.CLEAN, Physics.landing(back(15), 0, 1, false));
		assertEquals(RiderState.Landing.SKETCHY, Physics.landing(new Quaternionf(), 0, 1, true));
		// Over to the side, which is not sitting back however far it goes.
		assertEquals(RiderState.Landing.SKETCHY, Physics.landing(new Quaternionf().rotationZ(40 * Mth.DEG_TO_RAD), 0, 1, false));
	}

	@Test
	void sittingBackIsAgainstTheWayGoneWhicheverWayTheSkisFace() {
		assertEquals(RiderState.Landing.BACKSEAT, Physics.landing(back(40), 0, 1, false));
		// The same lean, going the other way: over the tips of skis gone backwards, which is not sitting back.
		assertEquals(RiderState.Landing.SKETCHY, Physics.landing(back(40), 0, -1, false));
		// Coming down standing still, there is nothing to sit back from.
		assertEquals(RiderState.Landing.SKETCHY, Physics.landing(back(40), 0, 0, false));
	}

	@Test
	void anUntidyLandingShakesTheSkierAndACleanOneDoesNot() {
		RiderState state = new RiderState();
		state.aloft = 30;
		Physics.land(state, 0, 1);
		assertEquals(RiderState.Landing.CLEAN, state.landing);
		assertEquals(0, state.shaken);
		assertEquals(30, state.flown);

		state = new RiderState();
		state.attitude.set(back(45));
		Physics.land(state, 0, 1);
		assertFalse(state.crashed);
		assertEquals(RiderState.Landing.BACKSEAT, state.landing);
		assertTrue(Math.abs(state.shaken) >= 0.6F - 1.0E-6F);

		state = new RiderState();
		state.airborne = true;
		Physics.hold(state, Gear.SKIS, true, 0, 0);
		Physics.land(state, 0, 1);
		assertEquals(RiderState.Landing.SKETCHY, state.landing);
		assertEquals(0.5F, Math.abs(state.shaken), 1.0E-6F);
		assertNull(state.grab);
	}

	@Test
	void aGrabCountsWhenHeldLongEnoughAndTheLongestIsTheOneTold() {
		RiderState state = new RiderState();
		state.airborne = true;
		// Too short to count.
		for (int tick = 0; tick < Physics.GRABBED - 1; tick++) {
			Physics.hold(state, Gear.SKIS, true, 1, 0);
		}
		assertEquals(Grab.TIP, state.grab);
		Physics.hold(state, Gear.SKIS, false, 0, 0);
		assertNull(state.grab);
		assertNull(state.best);
		// Long enough, and then a longer one of another.
		for (int tick = 0; tick < Physics.GRABBED; tick++) {
			Physics.hold(state, Gear.SKIS, true, 0, 1);
		}
		Physics.hold(state, Gear.SKIS, false, 0, 0);
		assertEquals(Grab.MUTE, state.best);
		for (int tick = 0; tick < Physics.GRABBED + 3; tick++) {
			Physics.hold(state, Gear.SKIS, true, 0, 0);
		}
		// Still held as they come down: it counts, being the longest.
		Physics.land(state, 0, 1);
		assertEquals(Grab.SAFETY, state.grabbed);
		assertNull(state.best);
	}

	@Test
	void theKeysPickTheGrabForEachKindOfGearAndItsNumberComesBack() {
		assertEquals(Grab.SAFETY, Grab.of(Gear.SKIS, 0, 0));
		assertEquals(Grab.TAIL, Grab.of(Gear.SKIS, -1, 1));
		assertEquals(Grab.JAPAN, Grab.of(Gear.SKIS, 0, -1));
		assertEquals(Grab.INDY, Grab.of(Gear.BOARD, 0, 0));
		assertEquals(Grab.NOSE, Grab.of(Gear.BOARD, 1, 0));
		assertEquals(Grab.MELON, Grab.of(Gear.BOARD, 0, 1));
		for (Grab grab : Grab.values()) {
			assertEquals(grab, Grab.of(Grab.code(grab)));
		}
		assertNull(Grab.of(Grab.code(null)));
		assertNull(Grab.of(200));
	}

	@Test
	void theGrabGoesWithTheAttitudeAndOneSentWithoutItHasNone() {
		AttitudePayload sent = new AttitudePayload(7, new Quaternionf(), true, Grab.MELON);
		ByteBuf buffer = Unpooled.buffer();
		AttitudePayload.CODEC.encode(buffer, sent);
		AttitudePayload got = AttitudePayload.CODEC.decode(buffer);
		assertEquals(Grab.code(Grab.MELON), got.grab());
		assertTrue(got.switched());

		// As an older one sends it: the attitude and whether it is switched, and nothing after.
		ByteBuf old = Unpooled.buffer();
		AttitudePayload.CODEC.encode(old, new AttitudePayload(7, 0, 0, 0, 1, true));
		old.writerIndex(old.writerIndex() - 1);
		got = AttitudePayload.CODEC.decode(old);
		assertEquals(0, got.grab());
		assertTrue(got.switched());
	}
}
