package dev.ski.client.config;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import dev.ski.client.input.Radio;
import dev.ski.core.route.Route;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientConfigTest {
	@TempDir Path folder;
	private final int[] channels = ClientConfig.radioChannel.clone();
	private final boolean[] backwards = ClientConfig.radioBackwards.clone();
	private final float turn = ClientConfig.radioTurn;
	private final int airRate = ClientConfig.airRate, jumpButton = ClientConfig.radioJumpButton, jumpChannel = ClientConfig.radioJumpChannel, body = ClientConfig.body, fallLook = ClientConfig.fallLook;
	private final float jumpRest = ClientConfig.radioJumpRest, jumpActive = ClientConfig.radioJumpActive;
	private final boolean grace = ClientConfig.radioGrace, radio = ClientConfig.radio, walls = ClientConfig.walls, xessMotion = ClientConfig.xessMotion;
	private final Route.Mode routeMode = ClientConfig.routeMode;
	private final int recommendReach = ClientConfig.recommendReach;

	@AfterEach
	void restoreSettings() {
		ClientConfig.routeMode = routeMode;
		ClientConfig.recommendReach = recommendReach;
		ClientConfig.radioGrace = grace;
		ClientConfig.radio = radio;
		ClientConfig.walls = walls;
		ClientConfig.xessMotion = xessMotion;
		System.arraycopy(channels, 0, ClientConfig.radioChannel, 0, channels.length);
		System.arraycopy(backwards, 0, ClientConfig.radioBackwards, 0, backwards.length);
		ClientConfig.radioTurn = turn;
		ClientConfig.airRate = airRate;
		ClientConfig.body = body;
		ClientConfig.fallLook = fallLook;
		ClientConfig.radioJumpButton = jumpButton;
		ClientConfig.radioJumpChannel = jumpChannel;
		ClientConfig.radioJumpRest = jumpRest;
		ClientConfig.radioJumpActive = jumpActive;
	}

	@Test
	void routeProfilesPersistAndOldOrUnknownSettingsUseBalanced() throws Exception {
		for (Route.Mode mode : Route.Mode.values()) {
			Files.writeString(folder.resolve("ski.properties"), "route_mode=" + mode.key() + "\n");
			ClientConfig.load(folder);
			assertEquals(mode, ClientConfig.routeMode);
			ClientConfig.save();
			ClientConfig.routeMode = Route.Mode.BALANCED;
			ClientConfig.load(folder);
			assertEquals(mode, ClientConfig.routeMode);
		}
		Files.writeString(folder.resolve("ski.properties"), "route_mode=unrecognized\n");
		ClientConfig.load(folder);
		assertEquals(Route.Mode.BALANCED, ClientConfig.routeMode);
		ClientConfig.routeMode = Route.Mode.FAST;
		Files.writeString(folder.resolve("ski.properties"), "route_reach=1024\n");
		ClientConfig.load(folder);
		assertEquals(Route.Mode.BALANCED, ClientConfig.routeMode);
	}

	@Test
	void defaultsMatchLeftThrottleOnChannelTwoAndRightPitchOnChannelThree() {
		assertEquals(1, ClientConfig.radioChannel[Radio.THROTTLE]);
		assertEquals(2, ClientConfig.radioChannel[Radio.PITCH]);
	}

	@Test
	void oldVerticalStickBindingsMigrateAndKeepDirectionWithTheirPhysicalChannels() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "radio_channels=0,1,3,2\nradio_backwards=false,true,false,false\nradio_turn=10\n");
		ClientConfig.load(folder);
		assertArrayEquals(new int[] {0, 2, 3, 1}, ClientConfig.radioChannel);
		assertFalse(ClientConfig.radioBackwards[Radio.PITCH]);
		assertTrue(ClientConfig.radioBackwards[Radio.THROTTLE]);
		Properties saved = new Properties();
		try (var reader = Files.newBufferedReader(folder.resolve("ski.properties"))) {
			saved.load(reader);
		}
		assertEquals("2", saved.getProperty("radio_layout"));
		assertEquals("0,2,3,1", saved.getProperty("radio_channels"));
		ClientConfig.load(folder);
		assertArrayEquals(new int[] {0, 2, 3, 1}, ClientConfig.radioChannel);
		assertTrue(ClientConfig.radioBackwards[Radio.THROTTLE]);
	}

	@Test
	void customBindingsAndExplicitNewLayoutsAreNotExchanged() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "radio_channels=6,4,5,1\n");
		ClientConfig.load(folder);
		assertArrayEquals(new int[] {6, 4, 5, 1}, ClientConfig.radioChannel);
		Files.writeString(folder.resolve("ski.properties"), "radio_layout=2\nradio_channels=0,1,3,2\n");
		ClientConfig.load(folder);
		assertArrayEquals(new int[] {0, 1, 3, 2}, ClientConfig.radioChannel);
	}

	@Test
	void fiveHundredDegreeTurnSettingSurvivesSavingAndLoading() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "radio_turn=100\n");
		ClientConfig.load(folder);
		assertEquals(500, ClientConfig.radioTurn * 20);
		ClientConfig.save();
		ClientConfig.radioTurn = 6;
		ClientConfig.load(folder);
		assertEquals(500, ClientConfig.radioTurn * 20);
	}

	@Test
	void aerialRateDefaultsToSevenHundredIsBoundedAndPersists() throws Exception {
		assertEquals(504, Math.round(dev.ski.rider.Tricks.AIR_RATE));
		assertEquals(700, ClientConfig.airRate);
		Files.writeString(folder.resolve("ski.properties"), "air_rate=900\n");
		ClientConfig.load(folder);
		assertEquals(900, ClientConfig.airRate);
		ClientConfig.save();
		ClientConfig.airRate = 700;
		ClientConfig.load(folder);
		assertEquals(900, ClientConfig.airRate);
		Files.writeString(folder.resolve("ski.properties"), "air_rate=9999\n");
		ClientConfig.load(folder);
		assertEquals(ClientConfig.AIR_RATE_MOST, ClientConfig.airRate);
		Files.writeString(folder.resolve("ski.properties"), "air_rate=0\n");
		ClientConfig.load(folder);
		assertEquals(ClientConfig.AIR_RATE_LEAST, ClientConfig.airRate);
	}

	@Test
	void bodyMotionIsBoundedAndPersistsAndIsWholeIfNothingIsSaid() throws Exception {
		assertEquals(100, ClientConfig.body);
		Files.writeString(folder.resolve("ski.properties"), "air_rate=900\n");
		ClientConfig.load(folder);
		assertEquals(100, ClientConfig.body);
		Files.writeString(folder.resolve("ski.properties"), "body_motion=150\n");
		ClientConfig.load(folder);
		assertEquals(150, ClientConfig.body);
		ClientConfig.save();
		ClientConfig.body = 100;
		ClientConfig.load(folder);
		assertEquals(150, ClientConfig.body);
		Files.writeString(folder.resolve("ski.properties"), "body_motion=0\n");
		ClientConfig.load(folder);
		assertEquals(0, ClientConfig.body);
		Files.writeString(folder.resolve("ski.properties"), "body_motion=9999\n");
		ClientConfig.load(folder);
		assertEquals(ClientConfig.BODY_MOST, ClientConfig.body);
		Files.writeString(folder.resolve("ski.properties"), "body_motion=-40\n");
		ClientConfig.load(folder);
		assertEquals(0, ClientConfig.body);
	}

	@Test
	void fallViewIsBoundedAndPersistsAndIsSomeIfNothingIsSaid() throws Exception {
		assertEquals(30, ClientConfig.fallLook);
		Files.writeString(folder.resolve("ski.properties"), "body_motion=150\n");
		ClientConfig.load(folder);
		assertEquals(30, ClientConfig.fallLook);
		Files.writeString(folder.resolve("ski.properties"), "view_fall=70\n");
		ClientConfig.load(folder);
		assertEquals(70, ClientConfig.fallLook);
		ClientConfig.save();
		ClientConfig.fallLook = 30;
		ClientConfig.load(folder);
		assertEquals(70, ClientConfig.fallLook);
		Files.writeString(folder.resolve("ski.properties"), "view_fall=9999\n");
		ClientConfig.load(folder);
		assertEquals(ClientConfig.FALL_LOOK_MOST, ClientConfig.fallLook);
		Files.writeString(folder.resolve("ski.properties"), "view_fall=-5\n");
		ClientConfig.load(folder);
		assertEquals(0, ClientConfig.fallLook);
	}

	@Test
	void jumpButtonsAndReversedThreePositionSwitchesPersist() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "radio_jump_button=5\n");
		ClientConfig.load(folder);
		assertEquals(5, ClientConfig.radioJumpButton);
		assertEquals(-1, ClientConfig.radioJumpChannel);
		ClientConfig.save();
		ClientConfig.radioJumpButton = -1;
		ClientConfig.load(folder);
		assertEquals(5, ClientConfig.radioJumpButton);
		Files.writeString(folder.resolve("ski.properties"), "radio_jump_channel=7\nradio_jump_rest=0\nradio_jump_active=-1\n");
		ClientConfig.load(folder);
		assertEquals(-1, ClientConfig.radioJumpButton);
		assertEquals(7, ClientConfig.radioJumpChannel);
		assertEquals(0, ClientConfig.radioJumpRest);
		assertEquals(-1, ClientConfig.radioJumpActive);
		ClientConfig.save();
		ClientConfig.radioJumpChannel = -1;
		ClientConfig.load(folder);
		assertEquals(7, ClientConfig.radioJumpChannel);
		assertTrue(Radio.switchDown(-1, ClientConfig.radioJumpRest, ClientConfig.radioJumpActive, false));
		assertFalse(Radio.switchDown(0, ClientConfig.radioJumpRest, ClientConfig.radioJumpActive, true));
	}

	@Test
	void graceOffTheGroundIsGivenIfNothingIsSaidAndPersistsWhenItIsNot() throws Exception {
		assertTrue(ClientConfig.radioGrace);
		Files.writeString(folder.resolve("ski.properties"), "radio_turn=10\n");
		ClientConfig.load(folder);
		assertTrue(ClientConfig.radioGrace);
		Files.writeString(folder.resolve("ski.properties"), "radio_grace=false\n");
		ClientConfig.load(folder);
		assertFalse(ClientConfig.radioGrace);
		ClientConfig.save();
		ClientConfig.radioGrace = true;
		ClientConfig.load(folder);
		assertFalse(ClientConfig.radioGrace);
	}

	@Test
	void recommendReachIsBoundedUpTo8192AndPersists() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "recommend_reach=8192\n");
		ClientConfig.load(folder);
		assertEquals(8192, ClientConfig.recommendReach);
		ClientConfig.save();
		ClientConfig.recommendReach = 2048;
		ClientConfig.load(folder);
		assertEquals(8192, ClientConfig.recommendReach);
		Files.writeString(folder.resolve("ski.properties"), "recommend_reach=99999\n");
		ClientConfig.load(folder);
		assertEquals(8192, ClientConfig.recommendReach);
		Files.writeString(folder.resolve("ski.properties"), "recommend_reach=10\n");
		ClientConfig.load(folder);
		assertEquals(512, ClientConfig.recommendReach);
	}

	@Test
	void experimentalAndRadioOptionsDefaultOffWhileXessMotionDefaultsOn() throws Exception {
		assertFalse(ClientConfig.walls, "wall riding is experimental and defaults off");
		assertTrue(ClientConfig.xessMotion, "Nano XeSS gear motion is enabled by default");
		assertFalse(ClientConfig.radio, "radio/joystick input is opt-in so standard gamepads stay inert");
		Files.writeString(folder.resolve("ski.properties"), "wall_ride=true\nxess_motion=false\nradio=true\n");
		ClientConfig.load(folder);
		assertTrue(ClientConfig.walls);
		assertFalse(ClientConfig.xessMotion);
		assertTrue(ClientConfig.radio);
		ClientConfig.save();
		ClientConfig.walls = false;
		ClientConfig.xessMotion = true;
		ClientConfig.radio = false;
		ClientConfig.load(folder);
		assertTrue(ClientConfig.walls);
		assertFalse(ClientConfig.xessMotion);
		assertTrue(ClientConfig.radio);
	}

	@Test
	void jumpSwitchCannotReuseThrottleAndInvalidCalibrationIsIgnored() throws Exception {
		Files.writeString(folder.resolve("ski.properties"), "radio_channels=0,2,3,1\nradio_jump_channel=1\n");
		ClientConfig.load(folder);
		assertEquals(-1, ClientConfig.radioJumpChannel);
		Files.writeString(folder.resolve("ski.properties"), "radio_jump_channel=7\nradio_jump_rest=NaN\n");
		ClientConfig.load(folder);
		assertEquals(-1, ClientConfig.radioJumpChannel);
	}
}
