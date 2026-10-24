package dev.ski.rider;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.core.rider.Forces;
import dev.ski.core.terrain.Surface;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class BoardTest {
	private static final float EXACT = 1.0E-3F;
	/** What an edge holds in a tick on level snow. */
	private static final double GRIP = 0.1;

	/** A rider on level ground, pointing a way and holding back as hard as is said. */
	private static RiderState rider(float heading, float plough) {
		RiderState state = new RiderState();
		state.gear = Gear.BOARD;
		state.heading = heading;
		state.plough = plough;
		state.contact = true;
		return state;
	}

	/** How far to the right of where a board points something goes, in degrees. */
	private static float off(RiderState state, double vx, double vz) {
		return Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-vx, vz)) - state.heading);
	}

	@Test
	void aBoardIsWhatSkisAreNotAndSkisAreAsTheyWere() {
		assertTrue(Gear.SKIS.poles && Gear.SKIS.climbs && Gear.SKIS.sidesteps && !Gear.SKIS.across);
		assertFalse(Gear.BOARD.poles || Gear.BOARD.climbs || Gear.BOARD.sidesteps || !Gear.BOARD.across);
		assertEquals(Physics.SKIM, Gear.SKIS.skim);
		assertEquals(Forces.DRAG_TUCK, Gear.SKIS.tuck);
		for (Surface surface : Surface.values()) {
			assertEquals(surface.drag, Gear.SKIS.drag(surface));
			assertEquals(surface == Surface.POWDER ? 0.95 : surface.drag, Gear.BOARD.drag(surface));
		}
		// A foot gets a board to less than poles get skis to, and more slowly; it is the slower in a tuck, lets go
		// the sooner, and is held up by water and by powder the more easily.
		assertEquals(0.12, Surface.SNOW.push * Gear.BOARD.push, 1.0E-9);
		assertTrue(Gear.BOARD.shove < Gear.SKIS.shove);
		assertTrue(Gear.BOARD.tuck > Gear.SKIS.tuck && Gear.BOARD.tuck < Forces.DRAG);
		assertTrue(Gear.BOARD.loose < Gear.SKIS.loose);
		assertTrue(Gear.BOARD.skim < Gear.SKIS.skim);
		assertTrue(Gear.BOARD.sink < Gear.SKIS.sink);
	}

	@Test
	void aBoardHeldBackIsAcrossItsWayInSixTicksWithTheChestToWhereItGoes() {
		for (float way : new float[] {0, 70, 180, -135}) {
			double vx = -Math.sin(Math.toRadians(way)), vz = Math.cos(Math.toRadians(way));
			RiderState state = rider(way, 1);
			for (int tick = 0; tick < 6; tick++) {
				float turn = Physics.swing(state, vx, vz);
				assertEquals(-Physics.SWING, turn, EXACT, "tick " + tick);
				state.heading += turn;
			}
			assertEquals(0, Physics.swing(state, vx, vz), EXACT);
			// To the right of the board is where its rider's chest is.
			assertEquals(90, off(state, vx, vz), EXACT);
		}
	}

	@Test
	void aBoardRiddenSwitchIsHeldBackWithTheChestToWhereItGoesAllTheSame() {
		for (float way : new float[] {0, 70, 180, -135}) {
			double vx = -Math.sin(Math.toRadians(way)), vz = Math.cos(Math.toRadians(way));
			RiderState state = rider(way, 1);
			state.chest = -1;
			for (int tick = 0; tick < 6; tick++) {
				float turn = Physics.swing(state, vx, vz);
				assertEquals(Physics.SWING, turn, EXACT, "tick " + tick);
				state.heading += turn;
			}
			assertEquals(0, Physics.swing(state, vx, vz), EXACT);
			assertEquals(-90, off(state, vx, vz), EXACT);
		}
	}

	@Test
	void aBoardCameDownTailFirstThatPointsWellPastARightAngleFromWhereItGoes() {
		for (float way : new float[] {0, 70, 180, -135}) {
			double vx = -0.5 * Math.sin(Math.toRadians(way)), vz = 0.5 * Math.cos(Math.toRadians(way));
			for (int from = -180; from <= 180; from += 5) {
				// Across its way it is held back and no more, and may be a little past that for a bump gone over.
				assertEquals(Math.abs(from) > 105, Physics.tailFirst(rider(way + from, 0), vx, vz), way + " from " + from);
			}
			// One that stands goes no way that it could point against.
			assertFalse(Physics.tailFirst(rider(way + 180, 0), vx * 0.02, vz * 0.02));
		}
	}

	@Test
	void aBoardTurnedAboutIsWhereItWasWithItsRiderAndPointsTheOtherWay() {
		for (int chest : new int[] {1, -1}) {
			RiderState state = rider(30, 0);
			state.chest = chest;
			state.held = 0.04;
			state.slide = -0.02;
			state.attitude.set(Attitude.upright(30));
			Attitude.rotateBody(state.attitude, 12, -7, 0);
			state.rememberAttitude(true);
			Attitude.rotateWorld(state.attitude, 9);
			state.heading += 9;
			state.rememberAttitude(false);
			// The chest is to the right of the board, which as the body is turned is where its x is less than nothing.
			Vector3f[] chests = new Vector3f[3], heads = new Vector3f[3];
			Quaternionf[] views = new Quaternionf[3];
			for (int i = 0; i < 3; i++) {
				chests[i] = state.attitude(i / 2F).transform(new Vector3f(-chest, 0, 0));
				heads[i] = state.attitude(i / 2F).transform(new Vector3f(0, 1, 0));
				views[i] = state.viewRotation(i / 2F, false);
			}
			float heading = state.heading, pointed = Attitude.heading(state.attitude, heading);
			state.turnAbout();
			assertEquals(-chest, state.chest);
			assertEquals(heading + 180, state.heading, EXACT);
			assertEquals(pointed + 180, Attitude.heading(state.attitude, state.heading), 0.01F);
			assertEquals(-0.04, state.held, 1.0E-9);
			assertEquals(0.02, state.slide, 1.0E-9);
			for (int i = 0; i < 3; i++) {
				assertEquals(0, chests[i].distance(state.attitude(i / 2F).transform(new Vector3f(-state.chest, 0, 0))), EXACT);
				assertEquals(0, heads[i].distance(state.attitude(i / 2F).transform(new Vector3f(0, 1, 0))), EXACT);
				assertEquals(0, Attitude.difference(views[i], state.viewRotation(i / 2F, false)), 0.01F);
				assertEquals(heading - 9 * (1 - i / 2F) + 180, state.heading(i / 2F), EXACT);
			}
			// And the same again has it as it was.
			state.turnAbout();
			assertEquals(chest, state.chest);
			assertEquals(0, chests[2].distance(state.attitude(1).transform(new Vector3f(-chest, 0, 0))), EXACT);
		}
	}

	@Test
	void theRiderOfABoardTurnedAboutLooksRoundByWayOfTheirChestToWhereItGoes() {
		// Looking along it as it was, they have half way round to look, and their chest is the side to do it by.
		assertEquals(180, Physics.lookRound(0, 1), EXACT);
		assertEquals(-180, Physics.lookRound(0, -1), EXACT);
		assertEquals(150, Physics.lookRound(30, 1), EXACT);
		assertEquals(240, Physics.lookRound(-60, 1), EXACT);
		assertEquals(-240, Physics.lookRound(420, -1), EXACT);
		// One who looked round behind their back already goes on that way.
		assertEquals(-80, Physics.lookRound(-100, 1), EXACT);
		assertEquals(80, Physics.lookRound(100, -1), EXACT);
	}

	@Test
	void eyesThatLookRoundSetOutSlowlyAndComeToRestSoAndAreThereInHalfASecondOrSo() {
		int[] takes = {10, 10, 12, 5, 4};
		float[] wholes = {180, -180, 240, -80, 2};
		for (int i = 0; i < wholes.length; i++) {
			float whole = wholes[i], fastest = 0;
			assertEquals(0, Physics.looked(whole, 0), 0);
			for (int tick = 1; tick <= takes[i]; tick++) {
				float step = Physics.looked(whole, tick) - Physics.looked(whole, tick - 1);
				assertTrue(step * whole > 0, whole + " at " + tick);
				fastest = Math.max(fastest, Math.abs(step));
			}
			// No tick of it is a jump: the first and the last are the least of them, and the most is not far over what all of them come to each.
			float first = Math.abs(Physics.looked(whole, 1)), last = Math.abs(whole - Physics.looked(whole, takes[i] - 1));
			assertTrue(first < 0.5F * fastest && last < 0.5F * fastest, whole + " sets out by " + first + " of " + fastest);
			assertTrue(fastest <= 1.5F * Math.abs(whole) / takes[i] + EXACT && fastest <= 30);
			assertTrue(Math.abs(Physics.looked(whole, takes[i] - 1)) < Math.abs(whole));
			// And then they are there, to the last of it.
			assertEquals(whole, Physics.looked(whole, takes[i]), 0);
			assertEquals(whole, Physics.looked(whole, takes[i] + 3), 0);
		}
	}

	@Test
	void whatIsLandedOnABoardIsToldWithWhichWayAboutItWasRiddenIntoIt() {
		for (int chest : new int[] {1, -1}) {
			RiderState state = rider(0, 0);
			state.chest = chest;
			state.attitude.set(Attitude.upright(0));
			state.twist = 180;
			Physics.land(state);
			assertEquals(180, state.spun);
			assertEquals(chest, state.rode);
			state.gear = Gear.SKIS;
			state.twist = 180;
			Physics.land(state);
			assertEquals(0, state.rode);
		}
	}

	@Test
	void aBoardIsPutAsFarAcrossAsItIsHeldBack() {
		RiderState state = rider(0, 0.5F);
		for (int tick = 0; tick < 20; tick++) {
			state.heading += Physics.swing(state, 0, 1);
		}
		assertEquals(45, off(state, 0, 1), EXACT);
		state.plough = 0;
		for (int tick = 0; tick < 20; tick++) {
			state.heading += Physics.swing(state, 0, 1);
		}
		assertEquals(0, off(state, 0, 1), EXACT);
	}

	@Test
	void aBoardThatStandsIsPutAcrossTheHillAndLeftAloneOnTheFlat() {
		RiderState state = rider(30, 1);
		assertEquals(0, Physics.swing(state, 0, 0), EXACT);
		assertEquals(0, Physics.swing(state, 0.01, -0.01), EXACT);
		// The ground rises to the south, and so it is north that is down.
		state.gradZ = 0.5;
		for (int tick = 0; tick < 20; tick++) {
			state.heading += Physics.swing(state, 0, 0);
		}
		assertEquals(90, off(state, 0, -1), EXACT);
		// Off the ground there is no hill to stand across.
		state.heading = 30;
		state.contact = false;
		assertEquals(0, Physics.swing(state, 0, 0), EXACT);
	}

	@Test
	void theEdgeTakesAllThatItHoldsWithTheBoardAcrossAndNothingWithItAlong() {
		assertEquals(GRIP, Physics.scrape(0, 1, GRIP), 1.0E-9);
		assertEquals(GRIP, Physics.scrape(0, -1, GRIP), 1.0E-9);
		assertEquals(0, Physics.scrape(1, 0, GRIP), 1.0E-9);
		assertEquals(0, Physics.scrape(0, 0, GRIP), 1.0E-9);
		assertEquals(GRIP * Math.sin(Math.PI / 4), Physics.scrape(Math.cos(Math.PI / 4), Math.sin(Math.PI / 4), GRIP), 1.0E-9);
		// Never more than there is: a board across a hill is held where it stands by what the hill pulls it with.
		assertEquals(0.02, Physics.scrape(0, 0.02, GRIP), 1.0E-9);
	}

	@Test
	void aBoardHeldBackStopsWithoutBeingTurnedFromItsWay() {
		for (double fast : new double[] {0.2, 0.6, 1.2}) {
			RiderState state = rider(0, 1);
			double vx = 0, vz = fast;
			int ticks = 0;
			while (Math.sqrt(vx * vx + vz * vz) > 1.0E-6) {
				assertTrue(++ticks < 40, "still going from " + fast);
				state.heading += Physics.swing(state, vx, vz);
				float yaw = state.heading * Mth.DEG_TO_RAD;
				double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);
				double along = vx * headX + vz * headZ, across = -vx * headZ + vz * headX;
				double going = Math.sqrt(along * along + across * across), left = going - Physics.scrape(along, across, GRIP);
				assertTrue(left < going);
				vx *= left / going;
				vz *= left / going;
				assertEquals(0, vx, 1.0E-9);
				assertTrue(vz >= 0);
			}
			// Six ticks to be across, in which it is slowing already, and a tenth of a block per tick for each one after.
			assertTrue(ticks <= 6 + Math.ceil(fast / GRIP), fast + " took " + ticks);
		}
	}
}
