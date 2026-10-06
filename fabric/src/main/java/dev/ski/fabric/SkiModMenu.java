package dev.ski.fabric;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

import dev.ski.client.SkiConfigScreen;

/** Had by Mod Menu, if that is there: what a player gets to from the list of mods, to set things. */
public class SkiModMenu implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return SkiConfigScreen::new;
	}
}
