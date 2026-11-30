package fr.pokeisland.pcui;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PokeIslandPcUi implements ModInitializer {
	public static final String MOD_ID = "pokeisland_pcui";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		LOGGER.info("[PokéIsland PC UI] Mod chargé.");
	}
}
