package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import dev.ski.SkiRoute;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SkiConfigTest {
	@TempDir Path folder;
	private final int[] channels = SkiConfig.radioChannel.clone();
	private final boolean[] backwards = SkiConfig.radioBackwards.clone();
	private final float turn = SkiConfig.radioTurn;
	private final int airRate = SkiConfig.airRate, jumpButton = SkiConfig.radioJumpButton, jumpChannel = SkiConfig.radioJumpChannel, body = SkiConfig.body, fallLook = SkiConfig.fallLook;
	private final float jumpRest = SkiConfig.radioJumpRest, jumpActive = SkiConfig.radioJumpActive;
	private final boolean grace = SkiConfig.radioGrace;
	private final SkiRoute.Mode routeMode = SkiConfig.routeMode;

	@AfterEach
	void restoreSettings() {
		SkiConfig.routeMode = routeMode;
		SkiConfig.radioGrace = grace;
		System.arraycopy(channels, 0, SkiConfig.radioChannel, 0, channels.length);
		System.arraycopy(backwards, 0, SkiConfig.radioBackwards, 0, backwards.length);
		SkiConfig.radioTurn = turn;
		SkiConfig.airRate = airRate;
		SkiConfig.body = body;
		SkiConfig.fallLook = fallLook;
		SkiConfig.radioJumpButton = jumpButton;
		SkiConfig.radioJumpChannel = jumpChannel;
		SkiConfig.radioJumpRest = jumpRest;
		SkiConfig.radioJumpActive = jumpActive;
	}

	@Test
	void routeProfilesPersistAndOldOrUnknownSettingsUseBalanced() throws Exception {
		for (SkiRoute.Mode mode : SkiRoute.Mode.values()) {
			Files.writeString(folder.resolve("ski.properties"), "route_mode=" + mode.key() + "\n");
			SkiConfig.load(folder);
			assertEquals(mode, SkiConfig.routeMode);
			SkiConfig.save();
			SkiConfig.routeMode = SkiRoute.Mode.BALANCED;
			SkiConfig.load(folder);
			assertEquals(mode, SkiConfig.routeMode);
		}
		Files.writeString(folder.resolve("ski.properties"), "route_mode=unrecognized\n");
		SkiConfig.load(folder);
		assertEquals(SkiRoute.Mode.BALANCED, SkiConfig.routeMode);
		SkiConfig.routeMode = SkiRoute.Mode.FAST;
		Files.writeString(folder.resolve("ski.properties"), "route_reach=1024\n");
		SkiConfig.load(folder);
		assertEquals(SkiRoute.Mode.BALANCED, SkiConfig.routeMode);
	}

	@Test
	void defaultsMatchLeftThrottleOnChannelTwoAndRightPitchOnChannelThree() {
		assertEquals(1, SkiConfig.radioChannel[SkiRadio.THROTTLE]);
		assertEquals(2, SkiConfig.radioChannel[SkiRadio.PITCH]);
	}

	@Test
	void oldVerticalStickBindingsMigrateAndKeepDirectionWithTheirPhysicalChannels() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "radio_channels=0,1,3,2\nradio_backwards=false,true,false,false\nradio_turn=10\n");
		SkiConfig.load(folder);
		assertArrayEquals(new int[] {0, 2, 3, 1}, SkiConfig.radioChannel);
		assertFalse(SkiConfig.radioBackwards[SkiRadio.PITCH]);
		assertTrue(SkiConfig.radioBackwards[SkiRadio.THROTTLE]);
		Properties saved = new Properties();
		try (var reader = Files.newBufferedReader(folder.resolve("ski.properties"))) {
			saved.load(reader);
		}
		assertEquals("2", saved.getProperty("radio_layout"));
		assertEquals("0,2,3,1", saved.getProperty("radio_channels"));
		SkiConfig.load(folder);
		assertArrayEquals(new int[] {0, 2, 3, 1}, SkiConfig.radioChannel);
		assertTrue(SkiConfig.radioBackwards[SkiRadio.THROTTLE]);
	}

	@Test
	void customBindingsAndExplicitNewLayoutsAreNotExchanged() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "radio_channels=6,4,5,1\n");
		SkiConfig.load(folder);
		assertArrayEquals(new int[] {6, 4, 5, 1}, SkiConfig.radioChannel);
		Files.writeString(folder.resolve("ski.properties"), "radio_layout=2\nradio_channels=0,1,3,2\n");
		SkiConfig.load(folder);
		assertArrayEquals(new int[] {0, 1, 3, 2}, SkiConfig.radioChannel);
	}

	@Test
	void fiveHundredDegreeTurnSettingSurvivesSavingAndLoading() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "radio_turn=100\n");
		SkiConfig.load(folder);
		assertEquals(500, SkiConfig.radioTurn * 20);
		SkiConfig.save();
		SkiConfig.radioTurn = 6;
		SkiConfig.load(folder);
		assertEquals(500, SkiConfig.radioTurn * 20);
	}

	@Test
	void aerialRateIsBoundedAndPersistsWithoutChangingOldDefaults() throws Exception {
		assertEquals(504, Math.round(dev.ski.SkiPhysics.AIR_RATE));
		Files.writeString(folder.resolve("ski.properties"), "air_rate=900\n");
		SkiConfig.load(folder);
		assertEquals(900, SkiConfig.airRate);
		SkiConfig.save();
		SkiConfig.airRate = 504;
		SkiConfig.load(folder);
		assertEquals(900, SkiConfig.airRate);
		Files.writeString(folder.resolve("ski.properties"), "air_rate=9999\n");
		SkiConfig.load(folder);
		assertEquals(SkiConfig.AIR_RATE_MOST, SkiConfig.airRate);
		Files.writeString(folder.resolve("ski.properties"), "air_rate=0\n");
		SkiConfig.load(folder);
		assertEquals(SkiConfig.AIR_RATE_LEAST, SkiConfig.airRate);
	}

	@Test
	void bodyMotionIsBoundedAndPersistsAndIsWholeIfNothingIsSaid() throws Exception {
		assertEquals(100, SkiConfig.body);
		Files.writeString(folder.resolve("ski.properties"), "air_rate=900\n");
		SkiConfig.load(folder);
		assertEquals(100, SkiConfig.body);
		Files.writeString(folder.resolve("ski.properties"), "body_motion=150\n");
		SkiConfig.load(folder);
		assertEquals(150, SkiConfig.body);
		SkiConfig.save();
		SkiConfig.body = 100;
		SkiConfig.load(folder);
		assertEquals(150, SkiConfig.body);
		Files.writeString(folder.resolve("ski.properties"), "body_motion=0\n");
		SkiConfig.load(folder);
		assertEquals(0, SkiConfig.body);
		Files.writeString(folder.resolve("ski.properties"), "body_motion=9999\n");
		SkiConfig.load(folder);
		assertEquals(SkiConfig.BODY_MOST, SkiConfig.body);
		Files.writeString(folder.resolve("ski.properties"), "body_motion=-40\n");
		SkiConfig.load(folder);
		assertEquals(0, SkiConfig.body);
	}

	@Test
	void fallViewIsBoundedAndPersistsAndIsSomeIfNothingIsSaid() throws Exception {
		assertEquals(30, SkiConfig.fallLook);
		Files.writeString(folder.resolve("ski.properties"), "body_motion=150\n");
		SkiConfig.load(folder);
		assertEquals(30, SkiConfig.fallLook);
		Files.writeString(folder.resolve("ski.properties"), "view_fall=70\n");
		SkiConfig.load(folder);
		assertEquals(70, SkiConfig.fallLook);
		SkiConfig.save();
		SkiConfig.fallLook = 30;
		SkiConfig.load(folder);
		assertEquals(70, SkiConfig.fallLook);
		Files.writeString(folder.resolve("ski.properties"), "view_fall=9999\n");
		SkiConfig.load(folder);
		assertEquals(SkiConfig.FALL_LOOK_MOST, SkiConfig.fallLook);
		Files.writeString(folder.resolve("ski.properties"), "view_fall=-5\n");
		SkiConfig.load(folder);
		assertEquals(0, SkiConfig.fallLook);
	}

	@Test
	void jumpButtonsAndReversedThreePositionSwitchesPersist() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "radio_jump_button=5\n");
		SkiConfig.load(folder);
		assertEquals(5, SkiConfig.radioJumpButton);
		assertEquals(-1, SkiConfig.radioJumpChannel);
		SkiConfig.save();
		SkiConfig.radioJumpButton = -1;
		SkiConfig.load(folder);
		assertEquals(5, SkiConfig.radioJumpButton);
		Files.writeString(folder.resolve("ski.properties"), "radio_jump_channel=7\nradio_jump_rest=0\nradio_jump_active=-1\n");
		SkiConfig.load(folder);
		assertEquals(-1, SkiConfig.radioJumpButton);
		assertEquals(7, SkiConfig.radioJumpChannel);
		assertEquals(0, SkiConfig.radioJumpRest);
		assertEquals(-1, SkiConfig.radioJumpActive);
		SkiConfig.save();
		SkiConfig.radioJumpChannel = -1;
		SkiConfig.load(folder);
		assertEquals(7, SkiConfig.radioJumpChannel);
		assertTrue(SkiRadio.switchDown(-1, SkiConfig.radioJumpRest, SkiConfig.radioJumpActive, false));
		assertFalse(SkiRadio.switchDown(0, SkiConfig.radioJumpRest, SkiConfig.radioJumpActive, true));
	}

	@Test
	void graceOffTheGroundIsGivenIfNothingIsSaidAndPersistsWhenItIsNot() throws Exception {
		assertTrue(SkiConfig.radioGrace);
		Files.writeString(folder.resolve("ski.properties"), "radio_turn=10\n");
		SkiConfig.load(folder);
		assertTrue(SkiConfig.radioGrace);
		Files.writeString(folder.resolve("ski.properties"), "radio_grace=false\n");
		SkiConfig.load(folder);
		assertFalse(SkiConfig.radioGrace);
		SkiConfig.save();
		SkiConfig.radioGrace = true;
		SkiConfig.load(folder);
		assertFalse(SkiConfig.radioGrace);
	}

	@Test
	void jumpSwitchCannotReuseThrottleAndInvalidCalibrationIsIgnored() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "radio_channels=0,2,3,1\nradio_jump_channel=1\n");
		SkiConfig.load(folder);
		assertEquals(-1, SkiConfig.radioJumpChannel);
		Files.writeString(folder.resolve("ski.properties"), "radio_jump_channel=7\nradio_jump_rest=NaN\n");
		SkiConfig.load(folder);
		assertEquals(-1, SkiConfig.radioJumpChannel);
	}
}
