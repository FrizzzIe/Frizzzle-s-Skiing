package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.serialization.Lifecycle;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SkiObservationsTest {
	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	private static LevelChunkSection section() {
		Registry<Biome> biomes = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
		Registry.register(biomes, Biomes.PLAINS.location(), new Biome.BiomeBuilder().hasPrecipitation(true)
				.temperature(0.8F).downfall(0.4F).mobSpawnSettings(MobSpawnSettings.EMPTY)
				.generationSettings(BiomeGenerationSettings.EMPTY)
				.specialEffects(new BiomeSpecialEffects.Builder().fogColor(0).waterColor(0).waterFogColor(0).skyColor(0).build()).build());
		biomes.freeze();
		return new LevelChunkSection(biomes);
	}

	@Test
	void countsStateChangesIncludingUnlockedWritesButNotNoOps() {
		LevelChunkSection section = section();
		SkiObservations.Section tracked = (SkiObservations.Section) section;
		long before = tracked.ski$revision();
		section.setBlockState(1, 2, 3, Blocks.STONE.defaultBlockState());
		assertEquals(before + 1, tracked.ski$revision());
		section.setBlockState(1, 2, 3, Blocks.STONE.defaultBlockState());
		assertEquals(before + 1, tracked.ski$revision());
		section.setBlockState(1, 2, 3, Blocks.SNOW_BLOCK.defaultBlockState(), false);
		assertEquals(before + 2, tracked.ski$revision());
	}

	@Test
	void bulkPacketsInvalidateEvenWhenTheSectionObjectStaysTheSame() {
		LevelChunkSection source = section(), destination = section();
		source.setBlockState(15, 0, 15, Blocks.POWDER_SNOW.defaultBlockState());
		SkiObservations.Section tracked = (SkiObservations.Section) destination;
		long before = tracked.ski$revision();
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			source.write(buffer);
			destination.read(buffer);
			assertEquals(before + 1, tracked.ski$revision());
			assertSame(Blocks.POWDER_SNOW.defaultBlockState(), destination.getBlockState(15, 0, 15));
		} finally {
			buffer.release();
		}
	}

	@Test
	void recountingAfterRawPaletteEditsInvalidatesTheSection() {
		LevelChunkSection section = section();
		SkiObservations.Section tracked = (SkiObservations.Section) section;
		long before = tracked.ski$revision();
		section.getStates().set(0, 0, 0, Blocks.STONE.defaultBlockState());
		section.recalcBlockCounts();
		assertEquals(before + 1, tracked.ski$revision());
		assertFalse(section.hasOnlyAir());
	}
}
