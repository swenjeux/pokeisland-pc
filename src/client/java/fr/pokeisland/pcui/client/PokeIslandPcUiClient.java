package fr.pokeisland.pcui.client;

import fr.pokeisland.pcui.PokeIslandPcUi;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;

import java.util.HashSet;
import java.util.Set;

public class PokeIslandPcUiClient implements ClientModInitializer {
	/** Écran du PC de Cobblemon. */
	public static final String PC_SCREEN_CLASS = "com.cobblemon.mod.common.client.gui.pc.PCGUI";

	/** Pour ne journaliser qu'une fois chaque type d'écran Cobblemon (aide au diagnostic). */
	private static final Set<String> LOGGED = new HashSet<>();

	@Override
	public void onInitializeClient() {
		ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
			String name = screen.getClass().getName();
			if (name.startsWith("com.cobblemon.") && LOGGED.add(name)) {
				PokeIslandPcUi.LOGGER.info("[PokéIsland PC UI] Écran Cobblemon ouvert : {}", name);
			}
			if (!PC_SCREEN_CLASS.equals(name)) {
				return;
			}

			PcOverlay overlay = new PcOverlay(screen);
			ScreenEvents.afterRender(screen).register((s, graphics, mouseX, mouseY, tickDelta) ->
					overlay.render(graphics, mouseX, mouseY));
			ScreenMouseEvents.allowMouseClick(screen).register((s, mouseX, mouseY, button) ->
					!overlay.mouseClicked(mouseX, mouseY, button));
			ScreenMouseEvents.allowMouseRelease(screen).register((s, mouseX, mouseY, button) ->
					!overlay.mouseReleased(mouseX, mouseY, button));
			ScreenKeyboardEvents.allowKeyPress(screen).register((s, key, scancode, modifiers) ->
					!overlay.keyPressed(key, scancode, modifiers));
			ScreenMouseEvents.allowMouseScroll(screen).register((s, mouseX, mouseY, horizontal, vertical) ->
					!overlay.mouseScrolled(vertical));
		});
	}
}
