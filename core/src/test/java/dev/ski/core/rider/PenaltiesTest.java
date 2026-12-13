package dev.ski.core.rider;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.core.terrain.Surface;
import org.junit.jupiter.api.Test;

class PenaltiesTest {
	@Test
	void surfaceProfilesDifferentiatePowderSnowIceGrassStoneAndFluid() {
		Penalties.SurfaceProfile snow = Penalties.surfaceProfile(Surface.SNOW, 0.0, Penalties.SNOW_NONE, false);
		Penalties.SurfaceProfile powder = Penalties.surfaceProfile(Surface.POWDER, 1.0, Penalties.SNOW_POWDER, false);
		Penalties.SurfaceProfile ice = Penalties.surfaceProfile(Surface.ICE, 0.0, Penalties.SNOW_NONE, false);
		Penalties.SurfaceProfile grass = Penalties.surfaceProfile(Surface.GRASS, 0.0, Penalties.SNOW_NONE, false);
		Penalties.SurfaceProfile stone = Penalties.surfaceProfile(Surface.NONE, 0.0, Penalties.SNOW_NONE, false);
		Penalties.SurfaceProfile water = Penalties.surfaceProfile(Surface.WATER, 0.0, Penalties.SNOW_NONE, false);

		assertTrue(powder.damageScale() < snow.damageScale());
		assertTrue(powder.impactForgive() > snow.impactForgive());
		assertTrue(powder.tiltBonus() > snow.tiltBonus());
		assertTrue(powder.tumbleFriction() > snow.tumbleFriction());
		assertTrue(powder.edgeCatchScale() < snow.edgeCatchScale());

		assertTrue(ice.damageScale() > snow.damageScale());
		assertTrue(ice.tumbleFriction() < snow.tumbleFriction());
		assertTrue(ice.edgeCatchScale() > snow.edgeCatchScale());

		assertTrue(grass.damageScale() > snow.damageScale());
		assertTrue(stone.damageScale() > ice.damageScale());
		assertTrue(stone.impactForgive() < ice.impactForgive());
		assertTrue(water.fluid());
		assertEquals(0.0, water.damageScale());
	}

	@Test
	void weightedGradientTracksDownhillAndResistsCrossSlopeTilt() {
		double g30 = Math.tan(Math.toRadians(30.0));
		double[] out = new double[2];

		// Riding straight down a 30-deg slope along +Z: 75% weight along travel (~23.4 deg).
		Penalties.weightedGradient(0, g30, 0, 1.0, out);
		assertEquals(0.0, out[0], 1.0E-9);
		assertEquals(0.75 * g30, out[1], 1.0E-9);

		// Traversing across a 30-deg side hill along +X: 35% weight across travel (~11.4 deg).
		Penalties.weightedGradient(0, g30, 1.0, 0, out);
		assertEquals(0.0, out[0], 1.0E-9);
		assertEquals(0.35 * g30, out[1], 1.0E-9);

		// Very steep cliff slope is capped at 40 deg.
		Penalties.weightedGradient(0, 2.0, 0, 1.0, out);
		assertEquals(Math.tan(Math.toRadians(40.0)), Math.hypot(out[0], out[1]), 1.0E-6);
	}

	@Test
	void landingEvaluationCoversHardImpactsCombinedOverloadAndEdgeCatch() {
		Penalties.SurfaceProfile snow = Penalties.surfaceProfile(Surface.SNOW, 0.0, Penalties.SNOW_NONE, false);

		// Clean landing at moderate speed and low impact.
		Penalties.LandingEval clean = Penalties.evaluateLanding(8F, 0F, 5F, 0.8, 0.3, false, snow);
		assertEquals(Penalties.Grade.CLEAN, clean.grade());

		// Heavy impact downgrades an otherwise upright landing to SKETCHY, BACKSEAT, or CRASH.
		assertEquals(Penalties.Grade.SKETCHY, Penalties.evaluateLanding(5F, 0F, 0F, 0.6, 0.85, false, snow).grade());
		assertEquals(Penalties.Grade.BACKSEAT, Penalties.evaluateLanding(5F, 0F, 0F, 0.6, 1.02, false, snow).grade());
		Penalties.LandingEval extreme = Penalties.evaluateLanding(5F, 0F, 0F, 0.6, 1.25, false, snow);
		assertEquals(Penalties.Grade.CRASH, extreme.grade());
		assertEquals(Penalties.CrashCause.IMPACT, extreme.cause());

		// Combined overload: 48 deg tilt alone survives, 48 deg tilt + hard 1.05 impact crashes.
		assertNotEquals(Penalties.Grade.CRASH, Penalties.evaluateLanding(48F, 0F, 0F, 0.5, 0.2, false, snow).grade());
		assertEquals(Penalties.Grade.CRASH, Penalties.evaluateLanding(48F, 0F, 0F, 0.5, 1.05, false, snow).grade());

		// Edge catch: high speed + 86 deg sideways ski misalignment crashes; 0 deg (including switch) does not.
		Penalties.LandingEval edgeCrash = Penalties.evaluateLanding(5F, 0F, 86F, 1.0, 0.2, false, snow);
		assertEquals(Penalties.Grade.CRASH, edgeCrash.grade());
		assertEquals(Penalties.CrashCause.EDGE_CATCH, edgeCrash.cause());

		Penalties.LandingEval edgeSketchy = Penalties.evaluateLanding(5F, 0F, 65F, 0.9, 0.2, false, snow);
		assertEquals(Penalties.Grade.SKETCHY, edgeSketchy.grade());

		// Heavy/tilted water landing forces plunging out of skim.
		Penalties.SurfaceProfile water = Penalties.surfaceProfile(Surface.WATER, 0.0, Penalties.SNOW_NONE, false);
		assertTrue(Penalties.evaluateLanding(5F, 0F, 0F, 1.0, 0.85, false, water).plungeWater());
		assertTrue(Penalties.evaluateLanding(50F, 0F, 0F, 1.0, 0.2, false, water).plungeWater());
	}

	@Test
	void damageFormulaMatchesRealisticAnchors() {
		Penalties.SurfaceProfile snow = Penalties.surfaceProfile(Surface.SNOW, 0.0, Penalties.SNOW_NONE, false);
		Penalties.SurfaceProfile powder = Penalties.surfaceProfile(Surface.POWDER, 1.0, Penalties.SNOW_POWDER, false);
		Penalties.SurfaceProfile stone = Penalties.surfaceProfile(Surface.NONE, 0.0, Penalties.SNOW_NONE, false);

		// 5.5-6 block flat snow drop -> ~1-1.5 HP light injury.
		double v6 = Math.sqrt(2.0 * Forces.GRAVITY * 6.0);
		float d6 = Penalties.landingDamage(v6, Penalties.Grade.SKETCHY, false, snow);
		assertTrue(d6 >= 1.0F && d6 <= 2.2F, "6-block snow damage was " + d6);

		// 11-12 block flat snow drop -> forced crash, roughly half-bar (~9-11 HP).
		double v11_5 = Math.sqrt(2.0 * Forces.GRAVITY * 11.5);
		float d11_5 = Penalties.landingDamage(v11_5, Penalties.Grade.CRASH, false, snow);
		assertTrue(d11_5 >= 8.0F && d11_5 <= 12.0F, "11.5-block snow damage was " + d11_5);

		// Smooth 30-deg slope landing with small normal component (0.25) deals zero damage.
		assertEquals(0F, Penalties.landingDamage(0.25, Penalties.Grade.CLEAN, false, snow));

		// Low-altitude head-first plant still deals meaningful floor damage (~3-4 HP on snow).
		float headSnow = Penalties.landingDamage(0.45, Penalties.Grade.CRASH, true, snow);
		assertTrue(headSnow >= 2.8F && headSnow <= 4.0F, "low head-first snow damage was " + headSnow);
		float headPowder = Penalties.landingDamage(0.45, Penalties.Grade.CRASH, true, powder);
		float headStone = Penalties.landingDamage(0.45, Penalties.Grade.CRASH, true, stone);
		assertTrue(headPowder < headSnow && headSnow < headStone);
	}

	@Test
	void wallCollisionTiersScaleWithLostSpeedAndHardness() {
		double stoneHard = Penalties.wallHardness(Surface.NONE);
		double snowHard = Penalties.wallHardness(Surface.SNOW);

		Penalties.WallEval graze = Penalties.evaluateWall(0.25, stoneHard);
		assertEquals(Penalties.WallTier.GRAZE, graze.tier());
		assertEquals(0F, graze.damage());

		Penalties.WallEval stagger = Penalties.evaluateWall(0.45, stoneHard);
		assertEquals(Penalties.WallTier.STAGGER, stagger.tier());
		assertTrue(stagger.damage() > 0F && stagger.damage() < 2.0F);

		Penalties.WallEval midCrash = Penalties.evaluateWall(0.65, stoneHard);
		assertEquals(Penalties.WallTier.CRASH, midCrash.tier());
		assertTrue(midCrash.damage() >= 3.5F && midCrash.damage() <= 7.0F);

		Penalties.WallEval fullCrash = Penalties.evaluateWall(1.30, stoneHard);
		assertEquals(Penalties.WallTier.CRASH, fullCrash.tier());
		assertTrue(fullCrash.damage() >= 20.0F, "full speed stone wall crash was " + fullCrash.damage());

		assertTrue(Penalties.evaluateWall(0.75, snowHard).damage() < Penalties.evaluateWall(0.75, stoneHard).damage());
	}
}
