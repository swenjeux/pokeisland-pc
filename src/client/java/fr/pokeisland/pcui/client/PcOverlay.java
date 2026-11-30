package fr.pokeisland.pcui.client;

import fr.pokeisland.pcui.PokeIslandPcUi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

/**
 * Couche dessinée par-dessus le PC de Cobblemon.
 *
 * Le PC d'origine reste l'écran réellement ouvert (il gère les paquets, la fermeture, etc.) :
 * on se contente de le recouvrir avec notre interface et de bloquer ses clics tant que
 * la nouvelle interface est active. Le bouton « Interface d'origine » retire simplement la couche.
 */
public class PcOverlay {
	/** Mémorisé pendant la session : true = nouvelle interface, false = interface d'origine. */
	private static boolean customUiEnabled = true;

	private final Screen screen;
	private final UiButton toOriginal = new UiButton("Interface d'origine", () -> customUiEnabled = false);
	private final UiButton toCustom = new UiButton("Nouveau design", () -> customUiEnabled = true);

	public PcOverlay(Screen screen) {
		this.screen = screen;
	}

	public boolean isActive() {
		return customUiEnabled;
	}

	public void render(GuiGraphics g, int mouseX, int mouseY) {
		Font font = Minecraft.getInstance().font;
		g.pose().pushPose();
		try {
			// On dessine au-dessus de tout (les modèles 3D des Pokémon du PC d'origine inclus).
			g.pose().translate(0.0F, 0.0F, 600.0F);
			if (customUiEnabled) {
				renderCustom(g, font, mouseX, mouseY);
			} else {
				toCustom.layout(6, 6, 110, 16);
				toCustom.render(g, font, mouseX, mouseY);
			}
		} catch (RuntimeException e) {
			// Sécurité : en cas de bug dans notre dessin, on rend la main au PC d'origine au lieu de planter.
			PokeIslandPcUi.LOGGER.error("[PokéIsland PC UI] Erreur de rendu, retour à l'interface d'origine", e);
			customUiEnabled = false;
		} finally {
			g.pose().popPose();
		}
	}

	private void renderCustom(GuiGraphics g, Font font, int mouseX, int mouseY) {
		int margin = 10;
		int x0 = margin;
		int y0 = margin;
		int x1 = screen.width - margin;
		int y1 = screen.height - margin;

		g.fill(x0, y0, x1, y1, Theme.BACKGROUND);
		Theme.outline(g, x0, y0, x1 - x0, y1 - y0, Theme.ACCENT);

		g.fill(x0, y0, x1, y0 + 24, Theme.HEADER);
		g.drawString(font, "PC PokéIsland", x0 + 10, y0 + 8, Theme.TEXT, false);

		toOriginal.layout(x1 - 138, y0 + 3, 130, 18);
		toOriginal.render(g, font, mouseX, mouseY);

		// Aperçu de la grille d'une boîte (6 colonnes x 5 lignes), vide pour l'instant.
		int cols = 6;
		int rows = 5;
		int slot = 30;
		int gap = 4;
		int gridW = cols * slot + (cols - 1) * gap;
		int gridH = rows * slot + (rows - 1) * gap;
		int gx = (screen.width - gridW) / 2;
		int gy = (screen.height - gridH) / 2;
		for (int r = 0; r < rows; r++) {
			for (int c = 0; c < cols; c++) {
				int sx = gx + c * (slot + gap);
				int sy = gy + r * (slot + gap);
				g.fill(sx, sy, sx + slot, sy + slot, Theme.SLOT);
				Theme.outline(g, sx, sy, slot, slot, Theme.SLOT_BORDER);
			}
		}
		g.drawCenteredString(font, "Aperçu de la grille - version de test (aucun Pokémon affiché pour l'instant)",
				screen.width / 2, gy - 16, Theme.MUTED);
		g.drawCenteredString(font, "Clique sur « Interface d'origine » pour utiliser le PC normal.",
				screen.width / 2, gy + gridH + 12, Theme.MUTED);
	}

	/** @return true si le clic est consommé (et ne doit donc pas atteindre le PC d'origine). */
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		UiButton toggle = customUiEnabled ? toOriginal : toCustom;
		if (button == 0 && toggle.contains(mouseX, mouseY)) {
			toggle.click();
			return true;
		}
		return customUiEnabled;
	}
}
