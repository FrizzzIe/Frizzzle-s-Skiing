package dev.ski.client.compat;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Array;
import java.lang.reflect.Proxy;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import dev.ski.core.terrain.TerrainSource;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Exercises the adapter with the actual DH API types, without initializing its renderer or database. */
@EnabledIfSystemProperty(named = "ski.lod.api.validation", matches = "true")
class DhApiContractTest {
	private static final String API = "com.seibel.distanthorizons.api.";
	@BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

	private static Object proxy(ClassLoader loader, String name, java.lang.reflect.InvocationHandler handler) throws Exception {
		return Proxy.newProxyInstance(loader, new Class<?>[] {loader.loadClass(API + name)}, handler);
	}

	@Test void bothInstalledApiVersionsDecodeAbsoluteHeightsAndReuseChunkReads() throws Exception {
		ClassLoader previous = Thread.currentThread().getContextClassLoader();
		for (String version : new String[] {"2.4.5-b", "3.3.3"}) {
			Path jar = Path.of(System.getProperty("ski.lod.api.directory"), "DistantHorizons-" + version + "-1.21.1-fabric-neoforge.jar");
			try (URLClassLoader loader = new URLClassLoader(new java.net.URL[] {jar.toUri().toURL()}, previous)) {
				Thread.currentThread().setContextClassLoader(loader);
				Object block = proxy(loader, "interfaces.block.IDhApiBlockStateWrapper", (p, method, args) -> method.getName().equals("getWrappedMcObject") ? Blocks.STONE.defaultBlockState() : null);
				Class<?> pointType = loader.loadClass(API + "objects.data.DhApiTerrainDataPoint");
				Object point = pointType.getMethod("create", byte.class, int.class, int.class, int.class, int.class,
						loader.loadClass(API + "interfaces.block.IDhApiBlockStateWrapper"), loader.loadClass(API + "interfaces.block.IDhApiBiomeWrapper"))
						.invoke(null, (byte) 0, 0, 15, -64, -60, block, null);
				Object array = Array.newInstance(pointType, 16, 16, 1);
				for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) Array.set(Array.get(Array.get(array, x), z), 0, point);
				Object result = loader.loadClass(API + "objects.DhApiResult").getMethod("createSuccess", Object.class).invoke(null, array);
				Object cache = proxy(loader, "interfaces.data.IDhApiTerrainDataCache", (p, method, args) -> null);
				AtomicInteger reads = new AtomicInteger();
				Object repository = proxy(loader, "interfaces.data.IDhApiTerrainDataRepo", (p, method, args) -> {
					if (method.getName().equals("createSoftCache")) return cache;
					if (method.getName().equals("getAllTerrainDataAtChunkPos")) { reads.incrementAndGet(); return result; }
					return null;
				});
				var unwrap = loader.loadClass(API + "interfaces.IDhApiUnsafeWrapper").getMethod("getWrappedMcObject");
				try (LodTerrain.Dh adapter = new LodTerrain.Dh(repository, null, unwrap)) {
					TerrainSource.Sample sample = adapter.at(-17, -33, 1);
					assertNotNull(sample, version);
					assertEquals(-60, sample.height(), version + " must not add minimum Y twice");
					assertEquals(TerrainSource.Kind.OPEN, sample.kind());
					adapter.at(-18, -34, 1);
					adapter.at(0, 0, 1);
					adapter.at(-17, -33, 1);
					assertEquals(2, reads.get(), version + " reuses both positive and negative chunk snapshots");
				}
			} finally { Thread.currentThread().setContextClassLoader(previous); }
		}
	}
}
