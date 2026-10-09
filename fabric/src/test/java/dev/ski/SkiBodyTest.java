package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Random;
import org.junit.jupiter.api.Test;

class SkiBodyTest {
	private static final float EXACT = 1.0E-3F;

	private static SkiBody.Seen snow() {
		SkiBody.Seen seen = new SkiBody.Seen();
		seen.skiing = true;
		seen.speed = 0.6;
		return seen;
	}

	private static SkiBody.Seen air() {
		SkiBody.Seen seen = snow();
		seen.airborne = true;
		return seen;
	}

	private static void ticks(SkiBody body, SkiBody.Seen seen, int ticks) {
		for (int i = 0; i < ticks; i++) {
			body.tick(seen);
		}
	}

	private static void still(SkiBody body) {
		for (float partialTick : new float[] {0, 0.5F, 1}) {
			assertEquals(0, body.load(partialTick), EXACT);
			assertEquals(0, body.lean(partialTick), EXACT);
			assertEquals(0, body.twist(partialTick), EXACT);
			assertEquals(0, body.fore(partialTick), EXACT);
			assertEquals(0, body.fold(partialTick), EXACT);
			assertEquals(0, body.drop(partialTick), EXACT);
			assertEquals(0, body.stow(partialTick), EXACT);
			assertEquals(0, body.reach(partialTick), EXACT);
			assertEquals(0, body.pull(partialTick), EXACT);
			assertEquals(0, body.bank(partialTick), EXACT);
			assertEquals(0, body.swing(partialTick), EXACT);
			assertEquals(0, body.flail(partialTick), EXACT);
			assertEquals(0, body.flailing(partialTick), EXACT);
			assertEquals(0, body.pitching(partialTick), EXACT);
			assertEquals(0, body.thrownOver(partialTick), EXACT);
			assertEquals(0, body.thrownSide(partialTick), EXACT);
			assertEquals(0, body.thrownRound(partialTick), EXACT);
		}
	}

	/** Has a skier go down for a jump, all the way and then some. */
	private static void gather(SkiBody body, SkiBody.Seen seen) {
		for (int tick = 1; tick <= 12; tick++) {
			seen.gather = Math.min(1, tick / 8F);
			body.tick(seen);
		}
	}

	@Test
	void aSkierDownForAJumpIsWoundUpAgainstWhatTheyMeanAndThrownIntoItAsTheyGo() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = snow();
		seen.readyRound = 1;
		seen.readyOver = -1;
		gather(body, seen);
		assertTrue(body.thrownRound(1) < -0.8F, "wound round " + body.thrownRound(1));
		assertTrue(body.thrownOver(1) > 0.8F, "wound over " + body.thrownOver(1));
		assertEquals(0, body.thrownSide(1), EXACT);
		seen.airborne = seen.sprung = true;
		seen.gather = 0;
		seen.climb = 0.5;
		ticks(body, seen, 3);
		assertTrue(body.thrownRound(1) > 0.4F, "thrown round " + body.thrownRound(1));
		assertTrue(body.thrownOver(1) < -0.4F, "thrown over " + body.thrownOver(1));
		ticks(body, seen, 30);
		assertEquals(0, body.thrownRound(1), 0.01F);
		assertEquals(0, body.thrownOver(1), 0.01F);
	}

	@Test
	void aJumpThatIsNotMadeOrMeantForNothingThrowsNobody() {
		// Let up from it on the ground, a skier comes back to how they stood, and little further.
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = snow();
		seen.readyRound = 1;
		gather(body, seen);
		seen.gather = 0;
		for (int tick = 0; tick < 30; tick++) {
			body.tick(seen);
			assertTrue(body.thrownRound(1) < 0.2F, "thrown at tick " + tick);
		}
		assertEquals(0, body.thrownRound(1), 0.01F);
		// And one who goes down for a jump without meaning anything by it only goes down.
		body = new SkiBody();
		seen = snow();
		gather(body, seen);
		seen.airborne = seen.sprung = true;
		seen.gather = 0;
		for (int tick = 0; tick < 10; tick++) {
			body.tick(seen);
			assertEquals(0, body.thrownOver(1), EXACT);
			assertEquals(0, body.thrownSide(1), EXACT);
			assertEquals(0, body.thrownRound(1), EXACT);
		}
	}

	@Test
	void aSkierWhoRunsStraightHasABodyThatDoesNothingOfItsOwn() {
		SkiBody body = new SkiBody();
		ticks(body, snow(), 200);
		still(body);
	}

	@Test
	void aTurnPressesTheLegsDownAsHardAsItIsLeantInto() {
		SkiBody gentle = new SkiBody(), hard = new SkiBody();
		SkiBody.Seen seen = snow();
		seen.roll = seen.edge = 20;
		ticks(gentle, seen, 80);
		seen.roll = seen.edge = 40;
		ticks(hard, seen, 80);
		assertEquals(SkiBody.LOAD * (1 / Math.cos(Math.toRadians(20)) - 1), gentle.load(1), EXACT);
		assertEquals(SkiBody.LOAD * (1 / Math.cos(Math.toRadians(40)) - 1), hard.load(1), EXACT);
		assertTrue(hard.load(1) > 4 * gentle.load(1));
		// To the left it is the same weight.
		seen.roll = seen.edge = -40;
		ticks(hard, seen, 80);
		assertEquals(SkiBody.LOAD * (1 / Math.cos(Math.toRadians(40)) - 1), hard.load(1), EXACT);
	}

	@Test
	void theBodyAboveTheHipsLeansLessIntoATurnThanTheLegsAndNeverBendsTooFarFromThem() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = snow();
		seen.roll = seen.edge = 30;
		for (int i = 0; i < 80; i++) {
			body.tick(seen);
			assertTrue(Math.abs(body.lean(1)) <= SkiBody.BENT + EXACT);
			assertTrue(body.lean(1) <= 0, "it is the legs that are further over");
		}
		assertEquals(-30 * SkiBody.ANGLED, body.lean(1), 0.01F);
		// Stood up out of the turn at once, the body is still on its way over, and comes after.
		seen.roll = seen.edge = 0;
		body.tick(seen);
		assertTrue(body.lean(1) > 5);
		ticks(body, seen, 80);
		assertEquals(0, body.lean(1), 0.01F);
	}

	@Test
	void skisThatTurnLeaveTheBodyBehindAndASlideTurnsItToFaceWhereItGoes() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = snow();
		seen.turn = 5;
		ticks(body, seen, 60);
		assertTrue(body.twist(1) < -5, "skis that turn right have the body to the left of them");
		seen.turn = 0;
		seen.slide = 0.3;
		ticks(body, seen, 60);
		assertTrue(body.twist(1) > 5, "sliding to the right, the body is turned to the right");
		seen.slide = 0;
		ticks(body, seen, 80);
		assertEquals(0, body.twist(1), 0.01F);
	}

	@Test
	void losingSpeedThrowsTheBodyForwardAndItComesBack() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = snow();
		ticks(body, seen, 20);
		float most = 0;
		for (int i = 0; i < 10; i++) {
			seen.speed -= 0.03;
			body.tick(seen);
			most = Math.max(most, body.fore(1));
		}
		assertTrue(most > 4);
		ticks(body, seen, 100);
		assertEquals(0, body.fore(1), 0.01F);
	}

	@Test
	void aSkierWhoHasOnlyJustBeenSeenDidNotComeToTheirSpeedInATick() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = snow();
		seen.speed = 1.2;
		ticks(body, seen, 40);
		still(body);
	}

	@Test
	void aLandingIsTakenByTheLegsThenTheBodyThenTheArms() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = snow();
		int foldPeak = 0, armsPeak = 0;
		float fold = 0, arms = 0, dropped = 0, flung = 0;
		for (int tick = 0; tick < 120; tick++) {
			// The legs give at once and come back.
			seen.compress = 0.3F * (float) Math.exp(-tick / 4.0);
			body.tick(seen);
			float hung = body.fold(1) - body.drop(1);
			if (body.fold(1) > fold) {
				fold = body.fold(1);
				foldPeak = tick;
			}
			if (hung > arms) {
				arms = hung;
				armsPeak = tick;
			}
			dropped = Math.max(dropped, body.drop(1));
			flung = Math.min(flung, body.drop(1));
		}
		assertTrue(foldPeak > 1, "the body gives after the legs have");
		assertTrue(armsPeak > foldPeak, "and the arms after the body");
		assertTrue(fold > 0.05F && fold < 0.3F);
		assertTrue(dropped > 0.02F, "the arms are left behind as the body goes down");
		assertTrue(flung < -0.02F, "and are still going down when it comes up");
		still(body);
	}

	@Test
	void leavingTheGroundUpwardPushesTheLegsOutStraight() {
		SkiBody body = new SkiBody();
		ticks(body, snow(), 5);
		SkiBody.Seen seen = air();
		seen.climb = 0.4;
		body.tick(seen);
		assertTrue(body.load(1) < -0.01F);
		// Dropping off an edge does not.
		body.rest();
		ticks(body, snow(), 5);
		seen.climb = -0.1;
		body.tick(seen);
		assertEquals(0, body.load(1), EXACT);
	}

	@Test
	void aSkierFoldsUpToTurnOverAndOpensOutToMeetTheGround() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = air();
		seen.pitching = 14;
		ticks(body, seen, 25);
		assertTrue(body.stow(1) > 0.9F);
		assertEquals(0, body.reach(1), EXACT);
		assertEquals(14, body.pitching(1), 0.01F);
		// Still turning over, but with the ground a tick away.
		seen.clear = 0.2;
		seen.climb = -0.3;
		ticks(body, seen, 12);
		assertTrue(body.reach(1) > 0.95F);
		assertTrue(body.stow(1) < 0.1F);
	}

	@Test
	void theGroundIsNotReachedForWhileItIsStillALongWayDown() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = air();
		seen.clear = 30;
		seen.climb = 0.2;
		ticks(body, seen, 25);
		assertEquals(0, body.reach(1), EXACT);
		// Hanging in the air with nothing to do, the legs are drawn up a little all the same.
		assertTrue(body.stow(1) > 0.15F && body.stow(1) < 0.4F);
		// Ground that comes up under a skier is as near as ground they fall to.
		seen.clear = 1.5;
		seen.climb = 0;
		seen.rise = 0.6;
		ticks(body, seen, 12);
		assertTrue(body.reach(1) > 0.9F);
	}

	@Test
	void turningRoundFastPullsTheArmsInAndThrowsThemTheWayItBegins() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = air();
		seen.yawing = 3;
		ticks(body, seen, 25);
		assertEquals(0, body.pull(1), EXACT);
		assertTrue(body.twist(1) > 2, "the shoulders go round ahead of the legs");
		seen.yawing = 15;
		body.tick(seen);
		assertTrue(body.swing(1) > 0.2F);
		ticks(body, seen, 25);
		assertTrue(body.pull(1) > 0.9F);
		assertEquals(0, body.swing(1), 0.01F);
		seen.yawing = -15;
		body.tick(seen);
		assertTrue(body.swing(1) < -0.2F);
	}

	@Test
	void goingOverSidewaysTakesTheShouldersFirst() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = air();
		seen.rolling = 10;
		ticks(body, seen, 30);
		assertTrue(body.bank(1) > 8);
		seen.rolling = -10;
		ticks(body, seen, 30);
		assertTrue(body.bank(1) < -8);
	}

	@Test
	void aLandingThatIsNotTidyThrowsTheArmsAboutAndATidyOneDoesNot() {
		SkiBody tidy = new SkiBody(), untidy = new SkiBody();
		ticks(tidy, air(), 15);
		ticks(tidy, snow(), 1);
		assertEquals(0, tidy.flailing(1), EXACT);
		assertEquals(0, tidy.fore(1), EXACT);

		SkiBody.Seen seen = air();
		seen.pitching = 10;
		ticks(untidy, seen, 15);
		seen = snow();
		seen.tiltAhead = 40;
		untidy.tick(seen);
		assertTrue(untidy.flailing(1) > 0.5F);
		assertTrue(untidy.fore(1) > 3, "the body goes on over the way it was going");
		seen.tiltAhead = 0;
		ticks(untidy, seen, 120);
		still(untidy);
	}

	@Test
	void whateverIsSeenTheBodyStaysWithinWhatABodyCanDo() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = new SkiBody.Seen();
		Random random = new Random(7);
		for (int tick = 0; tick < 5000; tick++) {
			if (random.nextInt(6) == 0) {
				seen.skiing = random.nextInt(8) != 0;
				seen.airborne = random.nextBoolean();
			}
			seen.roll = random.nextFloat() * 80 - 40;
			seen.edge = random.nextFloat() * 80 - 40;
			seen.turn = random.nextFloat() * 50 - 25;
			seen.speed = random.nextDouble() * 3;
			seen.slide = random.nextDouble() * 2 - 1;
			seen.climb = random.nextDouble() * 4 - 2;
			seen.rise = random.nextDouble() * 2 - 1;
			seen.clear = random.nextInt(5) == 0 ? Double.NaN : random.nextDouble() * 40 - 2;
			seen.compress = random.nextFloat() * 0.52F - 0.12F;
			seen.pitching = random.nextFloat() * 72 - 36;
			seen.rolling = random.nextFloat() * 72 - 36;
			seen.yawing = random.nextFloat() * 72 - 36;
			seen.tiltRight = random.nextFloat() * 180 - 90;
			seen.tiltAhead = random.nextFloat() * 180 - 90;
			body.tick(seen);
			for (float partialTick : new float[] {0, 0.3F, 1}) {
				assertTrue(Math.abs(body.load(partialTick)) < 0.5F);
				assertTrue(Math.abs(body.lean(partialTick)) <= SkiBody.BENT + EXACT);
				assertTrue(Math.abs(body.twist(partialTick)) <= 48 + EXACT);
				assertTrue(Math.abs(body.fore(partialTick)) <= 20 + EXACT);
				assertTrue(Math.abs(body.fold(partialTick)) < 1);
				assertTrue(Math.abs(body.drop(partialTick)) < 1);
				assertTrue(body.stow(partialTick) >= 0 && body.stow(partialTick) <= 1);
				assertTrue(body.reach(partialTick) >= 0 && body.reach(partialTick) <= 1);
				assertTrue(body.pull(partialTick) >= 0 && body.pull(partialTick) <= 1);
				assertTrue(Math.abs(body.bank(partialTick)) < 45);
				assertTrue(Math.abs(body.swing(partialTick)) <= 1);
				assertTrue(Math.abs(body.flail(partialTick)) <= 1.2F + EXACT);
				assertTrue(body.flailing(partialTick) >= 0 && body.flailing(partialTick) <= 1.2F + EXACT);
				assertTrue(Float.isFinite(body.pitching(partialTick)));
			}
		}
	}

	@Test
	void restingLetsGoOfEverythingAtOnce() {
		SkiBody body = new SkiBody();
		SkiBody.Seen seen = air();
		seen.pitching = 20;
		seen.rolling = 9;
		seen.yawing = -14;
		seen.clear = 0.5;
		ticks(body, seen, 20);
		seen = snow();
		seen.roll = seen.edge = 35;
		seen.turn = 8;
		seen.compress = 0.3F;
		seen.tiltRight = 50;
		ticks(body, seen, 3);
		body.rest();
		still(body);
		// And nothing is left over to come out later.
		ticks(body, snow(), 3);
		still(body);
	}
}
