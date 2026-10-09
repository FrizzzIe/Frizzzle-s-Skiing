package dev.ski;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Fixed terrain snapshots exercise the planner without world generation or rendering noise. */
class SkiRouteTest {

	record Case(String name, int reach, int scale, int terrain, double speed, SkiRoute.Wish wish, int planKind) {
		SkiRoute.Ground ground() {
			SkiRoute.Ground ground = new SkiRoute.Ground(-37, 19, reach, scale);
			Random random = new Random(731L + terrain);
			for (int cell = 0; cell < ground.height.length; cell++) {
				int x = cell % ground.side - ground.side / 2, z = cell / ground.side - ground.side / 2;
				double drop = Math.max(0, Math.min(reach * 0.7, z * scale - 4));
				ground.height[cell] = (float) (240 - Math.floor(drop / (terrain == 2 ? 1 : 2)));
				ground.kind[cell] = SkiRoute.OPEN;
				ground.surface[cell] = (byte) SkiTerrain.Surface.SNOW.ordinal();
				if (terrain == 1 && z == 12 && (x < 10 || x > 17)) ground.kind[cell] = SkiRoute.TREE;
				if (terrain == 3) ground.height[cell] = 240;
				if (terrain == 4) {
					ground.height[cell] += (float) (Math.sin(x * 0.11) * 2 + Math.cos(z * 0.09) * 2);
					if (random.nextDouble() < 0.07) ground.kind[cell] = (byte) (1 + random.nextInt(4));
					ground.surface[cell] = (byte) random.nextInt(SkiTerrain.Surface.LAND);
				}
				if (terrain == 5 && z > 8 && z < 15) ground.kind[cell] = SkiRoute.WET;
				if (terrain == 6) ground.surface[cell] = (byte) SkiTerrain.Surface.NONE.ordinal();
				if (terrain == 7) ground.height[cell] = (float) (240 - drop * 2);
			}
			ground.kind[ground.at(-36.5, 19.5)] = SkiRoute.OPEN;
			return ground;
		}

		SkiRoute route() {
			SkiRoute.Ground ground = ground();
			return SkiRoute.find(ground, -36.5, ground.height[ground.at(-36.5, 19.5)], 19.5, speed, plan(), wish);
		}

		SkiRoute plan() {
			if (planKind == 0) return null;
			double offset = planKind == 2 ? 250 : 0;
			return SkiRoute.of(new double[] {-36.5 + offset, -36.5 + offset}, new double[] {19.5, 219.5},
					new float[] {240, 170}, new byte[] {0, 0});
		}
	}

	static Case[] cases() {
		SkiRoute.Wish down = SkiRoute.Wish.down(SkiRoute.GENTLE);
		return new Case[] {
			new Case("slope", 64, 1, 0, 0, down, 0),
			new Case("trees", 64, 1, 1, 0, down, 0),
			new Case("steep", 64, 1, 2, 0.8, SkiRoute.Wish.down(0.15F), 0),
			new Case("flat", 64, 1, 3, 0, down, 0),
			new Case("mixed", 64, 1, 4, 0.9, down, 0),
			new Case("water", 64, 1, 5, 0, down, 0),
			new Case("walking", 64, 1, 6, 0, down, 0),
			new Case("cliff", 64, 1, 7, 0, down, 0),
			new Case("destination", 64, 1, 1, 0, SkiRoute.Wish.to(1F / 3, -65.5, 69.5), 0),
			new Case("uphill", 64, 1, 0, 0, SkiRoute.Wish.to(1F / 3, -36.5, -30.5), 0),
			new Case("unreachable", 64, 1, 5, 0, SkiRoute.Wish.to(1F / 3, -36.5, 69.5), 0),
			new Case("outside", 64, 1, 0, 0, SkiRoute.Wish.to(1F / 3, 200, 100), 0),
			new Case("join", 64, 1, 0, 0, down, 1),
			new Case("lost", 64, 1, 0, 0, down, 2),
			new Case("coarse", 512, 4, 4, 0.7, down, 0),
			new Case("local-max", 160, 1, 1, 0, down, 0),
			new Case("far-max", 4096, 16, 0, 0, down, 0),
			new Case("far-destination", 4096, 16, 2, 0, SkiRoute.Wish.to(1F / 3, 300, 1400), 0)
		};
	}

	static String fingerprint(SkiRoute route) throws Exception {
		if (route == null) return "null";
		MessageDigest digest = MessageDigest.getInstance("SHA-256");
		ByteBuffer data = ByteBuffer.allocate(32 + route.size * 29);
		data.putInt(route.size).putInt(route.seen).putInt(route.lost ? 1 : 0).putDouble(route.drop).putDouble(route.length);
		for (int i = 0; i < route.size; i++) {
			data.putDouble(route.x[i]).putDouble(route.z[i]).putFloat(route.ground[i]).putFloat(route.slope[i]).putFloat(route.speed[i]).put(route.surface[i]);
		}
		digest.update(data.array(), 0, data.position());
		return HexFormat.of().formatHex(digest.digest());
	}

	@Test
	void theCountryIsLookedAtForLongerAtATimeBehindAnOpenMapAndNoLongerOnceItIsShut() {
		try {
			for (long asked : new long[] {0, 1_500_000, 2_000_000, 3_000_000, 8_000_000}) {
				SkiRoute.hurried = false;
				assertEquals(asked, SkiRoute.slice(asked));
				SkiRoute.hurried = true;
				// Most of a tick, and not all of one.
				assertEquals(30_000_000, SkiRoute.slice(asked));
			}
			// What was to be looked at for longer than that still is.
			assertEquals(1_000_000_000L, SkiRoute.slice(1_000_000_000L));
		} finally {
			SkiRoute.hurried = false;
		}
	}

	/** A way over level ground through these places, on one kind of ground. */
	static SkiRoute through(SkiTerrain.Surface surface, double... places) {
		double[] x = new double[places.length / 2], z = new double[x.length];
		float[] ground = new float[x.length];
		byte[] surfaces = new byte[x.length];
		for (int i = 0; i < x.length; i++) {
			x[i] = places[2 * i];
			z[i] = places[2 * i + 1];
			ground[i] = 240;
			surfaces[i] = (byte) surface.ordinal();
		}
		return SkiRoute.of(x, z, ground, surfaces);
	}

	/** A way that goes south, round part of a circle to the west or the east, and on. */
	static SkiRoute round(double radius, double degrees, boolean west) {
		int steps = (int) Math.ceil(Math.toRadians(degrees) * radius);
		double[] places = new double[2 * (steps + 3)];
		places[1] = -40;
		for (int step = 0; step <= steps; step++) {
			double turned = Math.toRadians(degrees) * step / steps;
			places[2 + 2 * step] = (west ? -1 : 1) * radius * (1 - Math.cos(turned));
			places[3 + 2 * step] = radius * Math.sin(turned);
		}
		double turned = Math.toRadians(degrees), side = west ? -1 : 1;
		places[2 * steps + 4] = places[2 * steps + 2] + side * 40 * Math.sin(turned);
		places[2 * steps + 5] = places[2 * steps + 3] + 40 * Math.cos(turned);
		return through(SkiTerrain.Surface.SNOW, places);
	}

	@Test
	void aWayThatRunsStraightOrInStepsOrRoundAWideCurveHasNoBendToTellOf() {
		assertEquals(0, through(SkiTerrain.Surface.SNOW, 0, 0, 0, 80).bends().length);
		// Across the blocks at a slant, as a way that is looked for goes: now along them and now from corner to corner.
		double[] steps = new double[42];
		for (int i = 1; i < steps.length / 2; i++) {
			steps[2 * i] = steps[2 * i - 2] + (i % 2 == 0 ? 0 : 2);
			steps[2 * i + 1] = steps[2 * i - 1] + (i % 2 == 0 ? 3 : 2);
		}
		assertEquals(0, through(SkiTerrain.Surface.SNOW, steps).bends().length);
		assertEquals(0, round(30, 90, true).bends().length);
		// One corner that does not turn the way far is none either.
		assertEquals(0, through(SkiTerrain.Surface.SNOW, 0, 0, 0, 40, 20, 80).bends().length);
	}

	@Test
	void aCornerIsABendThatBeginsBeforeItAndEndsAfterAndTheSharperTheTighter() {
		SkiRoute square = through(SkiTerrain.Surface.SNOW, 0, 0, 0, 40, 40, 40), back = through(SkiTerrain.Surface.SNOW, 0, 0, 0, 40, 30, 10);
		assertEquals(1, square.bends().length);
		SkiRoute.Bend bend = square.bends()[0];
		// The corner is at the fortieth point, the points being a block apart.
		assertTrue(bend.from() < 40 && bend.from() > 40 - SkiRoute.BEND_SPAN && bend.to() > 40 && bend.to() < 40 + SkiRoute.BEND_SPAN, bend.toString());
		assertEquals(SkiRoute.BEND_SPAN / (Math.PI / 2), bend.radius(), 0.5);
		assertEquals(1, back.bends().length);
		assertTrue(back.bends()[0].radius() < bend.radius());
	}

	@Test
	void aCurveIsFoundAboutAsTightAsItIsAndOneEachWayIsTwoBends() {
		for (double radius : new double[] {5, 8}) {
			SkiRoute.Bend[] bends = round(radius, 180, radius == 5).bends();
			assertEquals(1, bends.length);
			assertEquals(radius, bends[0].radius(), 1.5);
		}
		// South, round to the east, and round to the south again.
		SkiRoute.Bend[] bends = through(SkiTerrain.Surface.SNOW, 0, 0, 0, 40, 40, 40, 40, 80).bends();
		assertEquals(2, bends.length);
		assertTrue(bends[0].to() < bends[1].from());
	}

	@Test
	void aBendThatIsOnlyJustOneIsToldOfOnce() {
		// Two corners the same way, each of them a bend, and between them the way is a little less tight than a bend is.
		double first = Math.toRadians(55), both = 2 * first, x = 12 * Math.sin(first), z = 12 * Math.cos(first);
		SkiRoute.Bend[] bends = through(SkiTerrain.Surface.SNOW, 0, -40, 0, 0, x, z, x + 40 * Math.sin(both), z + 40 * Math.cos(both)).bends();
		assertEquals(1, bends.length);
		assertTrue(bends[0].from() < 40 && bends[0].to() > 52, bends[0].toString());
	}

	@Test
	void theEdgesHoldThroughABendAtLessSpeedTheTighterItIsAndTheLessTheyHoldOnWhatItIsOver() {
		SkiRoute.Bend snow = through(SkiTerrain.Surface.SNOW, 0, 0, 0, 40, 40, 40).bends()[0], ice = through(SkiTerrain.Surface.ICE, 0, 0, 0, 40, 40, 40).bends()[0];
		// Across the way a skier is turned by v²/r, and the edges hold no more than GRIP on snow that is level.
		assertEquals(Math.sqrt(SkiRouteMotion.GRIP * snow.radius()), snow.limit(), 1.0E-4);
		assertEquals(snow.radius(), ice.radius());
		assertEquals(snow.limit() * Math.sqrt(SkiTerrain.Surface.ICE.grip), ice.limit(), 1.0E-4);
		assertTrue(round(5, 180, true).bends()[0].limit() < round(8, 180, true).bends()[0].limit());
	}

	@Test
	void routesMatchOriginalPlanner() throws Exception {
		// Full output hashes recorded with SkiRoute at 4e82a58, before the performance changes.
		String[] expected = {
			"5c1987baa67900cf3cc65a5f7b7a6ff3402371a29e62b8fa55c534af0af6e752", // slope
			"027dade5c4d7712f9fc49d0edbbd4ff6863d5fa52033405dff0f2bf47b242227", // trees
			"3345b4455f8cd1124d0473c4a0cd919cbcb530280f5e22f66224dca79f6a2e27", // steep
			"null", // flat
			"aa531b1fa974a2835be5fcef43f67d9a9cdebf7d4341c5cf281d758f75059cab", // mixed
			"null", // water
			"null", // walking
			"null", // cliff
			"9b8298516589deabbe7d4929b13be8bcaba4ad9bfbb9cf2edc00071a5851792f", // destination
			"c5fdc20b809a608458328679b6c130af83d654a4f15715dec97f8fd612c0a311", // uphill
			"48f0cc625c5faa21a8e6812ac2ec0dd775da218af892f2df41aa6fb1875c885a", // unreachable
			"71c8771f2b2073a6428e5522e4ff9bc9887dd0f155ccf047f5e74b3b95d99fb3", // outside
			"987fe47f12e315ed61cbc193434c8ca70c60d1ceaf3b9bb6350a88030a200d63", // join
			"39fc2a2178f21246bf76b97a3f815f6469eb4d6be3e379374e9945060c50ae6b", // lost
			"70d40ede03ff52c5cc556bd46f7de6818e0d1b776f93fdfbd9b60787bfeb6681", // coarse
			"bfe54f1b167edfa04a7fe92274a1981a4a5d5b3b65420ee2d8be1deb66552a03", // local-max
			"8088157ea635b89dec3d0f57f0e5a737afc338423e9c22e07db11f9094c6eeef", // far-max
			"e357752bf8dbc6e3e087f22280e770aa28d18ba34ef070701793ab6c9507c89b", // far-destination
		};
		Case[] cases = cases();
		assertEquals(expected.length, cases.length);
		for (int i = 0; i < cases.length; i++) {
			String actual = fingerprint(cases[i].route());
			assertEquals(expected[i], actual, cases[i].name);
		}
	}

	@Test
	void randomizedRoutesMatchOriginalPlanner() throws Exception {
		MessageDigest digest = MessageDigest.getInstance("SHA-256");
		Random random = new Random(926431);
		int routes = 0;
		for (int sample = 0; sample < 160; sample++) {
			int scale = 1 << (sample % 5);
			int radius = sample < 12 ? 1 + sample % 4 : 24;
			SkiRoute.Ground ground = new SkiRoute.Ground(-1000, -2000, radius * scale, scale);
			double angle = random.nextDouble() * Math.PI * 2, gradient = random.nextDouble() * 1.2;
			for (int cell = 0; cell < ground.height.length; cell++) {
				int x = cell % ground.side, z = cell / ground.side;
				double high = 240 + (Math.cos(angle) * x + Math.sin(angle) * z) * gradient * scale;
				ground.height[cell] = (float) (sample % 3 == 0 ? Math.floor(high) : high + random.nextDouble() * 0.3);
				ground.kind[cell] = random.nextDouble() < 0.08 ? (byte) (1 + random.nextInt(4)) : SkiRoute.OPEN;
				ground.surface[cell] = (byte) (sample % 4 == 0 ? random.nextInt(5) : SkiTerrain.Surface.SNOW.ordinal());
			}
			// Include each edge and corner, as well as interior starts and targets beyond the grid.
			int start = sample % 3 == 0 ? sample % 2 == 0 ? 0 : ground.height.length - 1 : random.nextInt(ground.height.length);
			ground.kind[start] = SkiRoute.OPEN;
			double x = ground.fromX + (start % ground.side + 0.5) * scale;
			double z = ground.fromZ + (start / ground.side + 0.5) * scale;
			float gentle = new float[] {0.05F, 0.15F, SkiRoute.GENTLE, 0.6F, 16F}[sample % 5];
			SkiRoute.Wish wish = sample % 2 == 0 ? SkiRoute.Wish.down(gentle)
					: SkiRoute.Wish.to(gentle, ground.fromX + random.nextDouble() * ground.side * scale * 1.5,
							ground.fromZ + random.nextDouble() * ground.side * scale * 1.5);
			SkiRoute route = SkiRoute.find(ground, x, ground.height[start], z, random.nextDouble() * 2, null, wish);
			if (route != null) routes++;
			digest.update(fingerprint(route).getBytes(java.nio.charset.StandardCharsets.UTF_8));
		}
		assertEquals(136, routes);
		assertEquals("c2b6e7e249900f12701fb4dc1e2a88a9228f6f2844c3b2875de7fc716ce3c022", HexFormat.of().formatHex(digest.digest()));
	}

	@Test
	@EnabledIfSystemProperty(named = "ski.route.benchmark", matches = "true")
	void benchmark() throws Exception {
		for (Case sample : cases()) {
			for (int warmup = 0; warmup < 4; warmup++) sample.route();
			long[] times = new long[7];
			String expected = fingerprint(sample.route());
			for (int run = 0; run < times.length; run++) {
				SkiRoute.Ground ground = sample.ground();
				SkiRoute plan = sample.plan();
				long before = System.nanoTime();
				SkiRoute route = SkiRoute.find(ground, -36.5, ground.height[ground.at(-36.5, 19.5)], 19.5, sample.speed, plan, sample.wish);
				times[run] = System.nanoTime() - before;
				assertEquals(expected, fingerprint(route), sample.name);
			}
			Arrays.sort(times);
			System.out.printf(java.util.Locale.ROOT, "BENCH %s %.3f ms%n", sample.name, times[times.length / 2] / 1e6);
		}
	}
}
