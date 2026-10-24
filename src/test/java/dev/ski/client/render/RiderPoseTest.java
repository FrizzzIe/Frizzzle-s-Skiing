package dev.ski.client.render;

import static org.junit.jupiter.api.Assertions.*;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class RiderPoseTest {
	/** The game's sines are looked up, and are no nearer than this. */
	private static final float EXACT = 0.02F;

	/** How far down the lowest edge of a foot is, for a leg that begins at a height and is swung so far forward and outward. */
	private static float sole(float hip, float knee, float spread) {
		return hip + RiderPose.LEG * (float) (Math.cos(spread) * Math.cos(knee)) + RiderPose.HALF_FOOT * (float) Math.sin(knee);
	}

	/** How far from the middle that foot is. */
	private static float wide(float knee, float spread) {
		return -RiderPose.HIP_X + RiderPose.LEG * (float) (Math.sin(spread) * Math.cos(knee));
	}

	/** A skier who stands so, with nothing else about them than what is asked for. */
	private static RiderPose stance(float knee, float body, float tilt, float twist, float armX, float armZ) {
		RiderPose.Legs legs = RiderPose.legs(knee, 0.05F, 0, tilt, 0);
		Vector3f turned = RiderPose.torso(body, tilt, twist);
		float neckX = -RiderPose.LEG * (float) (Math.cos(body) * Math.sin(tilt)), neckY = legs.hip() - RiderPose.LEG * (float) (Math.cos(body) * Math.cos(tilt));
		return new RiderPose(1, knee, legs.kneeRight(), legs.kneeLeft(), body, turned.x, turned.y, turned.z, neckX, neckY, legs.hip(), legs.hipRight(), legs.hipLeft(),
				RiderPose.LEG * (float) Math.sin(body), 0.05F, 0, 0, 0, 0, 0, armX, armZ, armX, armZ, 0, 0, 0);
	}

	@Test
	void aSkierWhoDoesNotLeanStandsAsTheyDidBeforeTheirBodyDidAnythingOfItsOwn() {
		for (float knee : new float[] {0, 0.1F, 0.2F, 0.5F, 0.9F, 1.3F}) {
			for (float spread : new float[] {0, 0.05F, 0.28F}) {
				float hip = 2 * RiderPose.LEG - RiderPose.LEG * (float) Math.cos(knee) - RiderPose.HALF_FOOT * (float) Math.sin(knee);
				for (RiderPose.Legs legs : new RiderPose.Legs[] {RiderPose.legs(knee, spread, 0, 0, 1), RiderPose.legs(knee, spread, 0.6F, 0, 0)}) {
					assertEquals(hip, legs.hip(), EXACT);
					assertEquals(legs.hip(), legs.hipRight());
					assertEquals(legs.hip(), legs.hipLeft());
					assertEquals(knee, legs.kneeRight());
					assertEquals(knee, legs.kneeLeft());
				}
			}
		}
	}

	@Test
	void bothFeetOfALeaningSkierAreOnTheSnow() {
		for (float knee : new float[] {0.3F, 0.5F, 0.7F}) {
			for (float spread : new float[] {0.05F, 0.1F, 0.2F}) {
				float level = sole(RiderPose.legs(knee, spread, 0, 0, 1).hip(), knee, spread);
				for (int degrees = -40; degrees <= 40; degrees += 5) {
					for (float tilt : new float[] {-0.3F, -0.15F, 0, 0.15F}) {
						float roll = (float) Math.toRadians(degrees), slope = (float) Math.tan(roll);
						RiderPose.Legs legs = RiderPose.legs(knee, spread, roll, tilt, 1);
						String told = "knee " + knee + " spread " + spread + " roll " + degrees + " tilt " + tilt;
						// Leant to the right, the snow is nearer on the right, which in the model is where x is less than nothing.
						assertEquals(level - wide(legs.kneeRight(), spread) * slope, sole(legs.hipRight(), legs.kneeRight(), spread), 0.05F, told);
						assertEquals(level + wide(legs.kneeLeft(), spread) * slope, sole(legs.hipLeft(), legs.kneeLeft(), spread), 0.05F, told);
						// The hips are tipped as the body is, and neither leg is swung back from where it was.
						assertEquals(2 * -RiderPose.HIP_X * (float) Math.sin(tilt), legs.hipRight() - legs.hipLeft(), EXACT, told);
						assertEquals(legs.hip(), (legs.hipRight() + legs.hipLeft()) / 2, 1.0E-4F);
						assertEquals(knee, Math.min(legs.kneeRight(), legs.kneeLeft()), told);
					}
				}
			}
		}
	}

	@Test
	void theLegOnTheInsideOfATurnIsTheOneThatFoldsAndTheHipsComeDown() {
		float upright = RiderPose.legs(0.5F, 0.1F, 0, 0, 1).hip();
		RiderPose.Legs right = RiderPose.legs(0.5F, 0.1F, (float) Math.toRadians(35), 0, 1), left = RiderPose.legs(0.5F, 0.1F, (float) Math.toRadians(-35), 0, 1);
		assertTrue(right.kneeRight() > 0.75F);
		assertEquals(0.5F, right.kneeLeft());
		assertTrue(right.hip() > upright + 1, "in the model, down is more");
		// The other way it is the other leg, and no different for that.
		assertEquals(right.kneeRight(), left.kneeLeft(), 1.0E-4F);
		assertEquals(0.5F, left.kneeRight());
		assertEquals(right.hip(), left.hip(), 1.0E-4F);
		// The harder the lean, the further; and half held to the snow is half as far.
		RiderPose.Legs gentle = RiderPose.legs(0.5F, 0.1F, (float) Math.toRadians(15), 0, 1), half = RiderPose.legs(0.5F, 0.1F, (float) Math.toRadians(35), 0, 0.5F);
		assertTrue(gentle.kneeRight() > 0.5F && gentle.kneeRight() < right.kneeRight());
		assertTrue(gentle.hip() > upright && gentle.hip() < right.hip());
		assertEquals((upright + right.hip()) / 2, half.hip(), EXACT);
	}

	@Test
	void aLegIsNeverSwungFurtherForwardThanALegCanBe() {
		for (float knee : new float[] {0, 0.05F, 0.2F, 1.1F, 1.3F}) {
			for (int degrees = -60; degrees <= 60; degrees += 10) {
				RiderPose.Legs legs = RiderPose.legs(knee, 0.28F, (float) Math.toRadians(degrees), degrees / 100F, 1);
				assertTrue(legs.kneeRight() >= knee && legs.kneeRight() <= 1.45F + 1.0E-4F);
				assertTrue(legs.kneeLeft() >= knee && legs.kneeLeft() <= 1.45F + 1.0E-4F);
				assertTrue(Float.isFinite(legs.hip()));
			}
		}
		// A skier who has only begun to take up the stance does not jump into it for leaning a little.
		assertEquals(0.05F, RiderPose.legs(0.05F, 0.1F, 0.002F, 0, 1).kneeRight(), 0.03F);
	}

	@Test
	void theBodyBendsAboutTheHipsAndTakesTheShouldersWithIt() {
		for (float body : new float[] {-0.2F, 0, 0.55F, 1.2F}) {
			for (float tilt : new float[] {-0.6F, -0.2F, 0, 0.3F}) {
				for (float twist : new float[] {-0.8F, 0, 0.4F}) {
					RiderPose stance = stance(0.5F, body, tilt, twist, -0.75F, 0.3F);
					Quaternionf turned = new Quaternionf().rotationZYX(stance.bodyZ(), stance.bodyY(), stance.bodyX());
					// As the game turns a part of a model: about z, then y, then x, from where it begins.
					String told = "body " + body + " tilt " + tilt + " twist " + twist;
					// The same turning as the three that it is made of, one after another.
					Quaternionf meant = new Quaternionf().rotationZ(-tilt).rotateX(body).rotateY(twist);
					assertEquals(1, Math.abs(meant.dot(turned)), 1.0E-4F, told);
					Vector3f neck = new Vector3f(stance.neckX(), stance.neckY(), 0);
					Vector3f hips = new Vector3f(0, RiderPose.LEG, 0).rotate(turned).add(neck);
					assertEquals(0, hips.x, EXACT, told);
					assertEquals(stance.hipY(), hips.y, EXACT, told);
					assertEquals(stance.hipZ(), hips.z, EXACT, told);

					Vector3f right = stance.shoulder(1), left = stance.shoulder(-1);
					assertEquals(10, right.distance(left), EXACT);
					Vector3f between = new Vector3f(right).add(left).mul(0.5F), collar = new Vector3f(0, 2, 0).rotate(turned).add(neck);
					assertEquals(0, between.distance(collar), EXACT);
				}
			}
		}
	}

	@Test
	void bentAndTurnedToTheRightTheBodyHasItsRightShoulderLowerAndFurtherBack() {
		RiderPose upright = stance(0.5F, 0.55F, 0, 0, -0.75F, 0.3F);
		assertEquals(0, upright.bodyY());
		assertEquals(0, upright.bodyZ());
		assertEquals(0.55F, upright.bodyX());
		assertEquals(upright.shoulder(1).y, upright.shoulder(-1).y, 1.0E-4F);
		assertEquals(-5, upright.shoulder(1).x, 1.0E-4F);
		assertEquals(upright.neckY() + 2 * (float) Math.cos(0.55), upright.shoulder(1).y, EXACT);
		assertEquals(2 * (float) Math.sin(0.55), upright.shoulder(1).z, EXACT);

		RiderPose bent = stance(0.5F, 0.55F, 0.3F, 0, -0.75F, 0.3F);
		assertTrue(bent.shoulder(1).y > bent.shoulder(-1).y + 2, "in the model, down is more");
		assertTrue(bent.neckX() < -2, "and the player's right is where x is less than nothing");
		assertTrue(bent.hipRight() > bent.hipLeft());

		RiderPose turned = stance(0.5F, 0, 0, 0.4F, -0.75F, 0.3F);
		assertTrue(turned.shoulder(1).z > 1.5F && turned.shoulder(-1).z < -1.5F, "the front is where z is less than nothing");
		assertEquals(turned.shoulder(1).y, turned.shoulder(-1).y, EXACT);
	}

	@Test
	void aSkiersWeightIsAboutHalfWayUpThemAndComesDownAsTheyFoldUp() {
		Vector3f standing = stance(0.5F, 0.55F, 0, 0, -0.75F, 0.3F).middle();
		assertEquals(0, standing.x, 1.0E-4F);
		assertEquals(0.82F, standing.y, 0.04F);
		assertTrue(standing.z > 0.05F && standing.z < 0.25F, "sat back a little over the heels");
		// Not far from where a body that is held stiff turns over about.
		assertTrue(standing.distance(new Vector3f(0, RiderPose.MIDDLE, 0)) < 0.25F);

		Vector3f folded = stance(1.2F, 1.4F, 0, 0, -1.1F, 0.1F).middle();
		assertTrue(folded.y < standing.y - 0.25F);
		assertTrue(folded.y > 0.2F);

		// Bent to the right, the weight is to the right: here that is where x is more than nothing.
		Vector3f bent = stance(0.5F, 0.55F, 0.4F, 0, -0.75F, 0.3F).middle();
		assertTrue(bent.x > 0.03F);
		assertEquals(-bent.x, stance(0.5F, 0.55F, -0.4F, 0, -0.75F, 0.3F).middle().x, 1.0E-3F);
	}

	@Test
	void aRiderIsOverTheToeEdgeLeaningToTheRightOfTheirBoardAndOverNeitherInTheAir() {
		assertEquals(0, RiderPose.edge(0, 1), 1.0E-6F);
		assertEquals(0.5F, RiderPose.edge(20, 1), 1.0E-6F);
		assertEquals(-0.5F, RiderPose.edge(-20, 1), 1.0E-6F);
		// No further than all the way, however far they lean.
		assertEquals(1, RiderPose.edge(70, 1), 1.0E-6F);
		assertEquals(-1, RiderPose.edge(-70, 1), 1.0E-6F);
		assertEquals(0, RiderPose.edge(40, 0), 1.0E-6F);
		assertEquals(-0.25F, RiderPose.edge(-40, 0.25F), 1.0E-6F);
	}
}
