package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import dev.ski.SkiTerrain;
import dev.ski.SkiTerrainSource;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowyDirtBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SkiVoxyTerrainTest {
	@BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

	/** An in-memory store with Voxy's real leaf encoding and section ownership rules. */
	public static final class Engine {
		int reads, releases;
		boolean failCopy;
		public Section acquireIfExists(int level, int x, int y, int z) {
			assertEquals(0, level);
			reads++;
			if (y != -1 || x != -1 || z != -2) return null;
			long[] data = new long[32 * 32 * 32];
			// Absolute Y -5, every column has snow lying on it. Light/biome bits must not become block IDs.
			for (int cx = 0; cx < 32; cx++) for (int cz = 0; cz < 32; cz++) data[(27 << 10) | (cz << 5) | cx] = (7L << 27) | (15L << 56) | (3L << 47);
			return new Section(this, data);
		}
		public BlockState getBlockStateFromBlockId(int id) { assertEquals(7, id); return Blocks.GRASS_BLOCK.defaultBlockState().setValue(SnowyDirtBlock.SNOWY, true); }
	}
	public record Section(Engine engine, long[] data) {
		public long[] copyData() { if (engine.failCopy) throw new IllegalStateException("copy failed"); return data.clone(); }
		public int release() { engine.releases++; return 0; }
	}
	private static SkiLodTerrain.Voxy adapter(Engine engine) throws Exception {
		return new SkiLodTerrain.Voxy(new SkiLodTerrain.VoxyAccess(engine, engine,
				Engine.class.getMethod("acquireIfExists", int.class, int.class, int.class, int.class), Section.class.getMethod("copyData"),
				Section.class.getMethod("release"), Engine.class.getMethod("getBlockStateFromBlockId", int.class)), -64, 64);
	}

	@Test void decodesNegativeCoordinatesAndCopiesEachTileOnceThenReleases() throws Exception {
		Engine engine = new Engine();
		try (var source = adapter(engine)) {
			var sample = source.at(-17, -33, 1);
			assertNotNull(sample);
			assertEquals(-4, sample.height());
			assertEquals(SkiTerrain.Surface.SNOW, sample.surface());
			assertEquals(SkiTerrainSource.Kind.OPEN, sample.kind());
			assertEquals(4, engine.reads);
			assertEquals(1, engine.releases);
			source.at(-18, -34, 1);
			assertEquals(4, engine.reads);
			assertNull(source.at(0, 0, 1));
			assertEquals(8, engine.reads);
		}
	}

	@Test void releasesSectionsOnFailureAndUsesDhFallbackInsteadOfCrashing() throws Exception {
		Engine engine = new Engine();
		engine.failCopy = true;
		AtomicInteger fallbackReads = new AtomicInteger();
		try (var source = new SkiLodTerrain.Combined(List.of(new SkiLodTerrain.Safe("Voxy test fixture", adapter(engine)),
				(x, z, scale) -> { fallbackReads.incrementAndGet(); return new SkiTerrainSource.Sample(88, SkiTerrainSource.Kind.OPEN, SkiTerrain.Surface.ICE, 1); }))) {
			assertEquals(88, source.at(-17, -33, 1).height());
			assertEquals(1, engine.releases);
			source.at(-18, -34, 1);
			assertEquals(2, fallbackReads.get());
			assertEquals(1, engine.releases, "A failing adapter is skipped for the rest of its job");
		}
	}

	@Test void anInstallationWithoutEitherLodModNeedsNoOptionalClasses() {
		SkiLodTerrain.init(ignored -> false);
		assertNull(SkiLodTerrain.open(null));
	}
}
