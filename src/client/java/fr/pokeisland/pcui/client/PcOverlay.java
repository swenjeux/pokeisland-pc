package fr.pokeisland.pcui.client;

import fr.pokeisland.pcui.PokeIslandPcUi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;

/**
 * Couche dessinée par-dessus le PC de Cobblemon.
 *
 * Le PC d'origine reste l'écran réellement ouvert (il gère les paquets, la fermeture, etc.) :
 * on se contente de le recouvrir avec notre interface et de bloquer ses clics tant que
 * la nouvelle interface est active. Le bouton « Interface d'origine » retire simplement la couche.
 *
 * Version 0.2 : affiche les vrais Pokémon, boîte par boîte, en lecture seule.
 */
public class PcOverlay {
	private static final int GOLD = 0xFFFFD54F;
	private static final int REFRESH_FRAMES = 10;
	private static final int COLS = 6;
	private static final int ROWS = 5;
	private static final int GAP = 4;

	/** Mémorisés pendant la session. */
	private static boolean customUiEnabled = true;
	private static int currentBox = 0;

	private final Screen screen;
	private final UiButton toOriginal = new UiButton("Interface d'origine", () -> customUiEnabled = false);
	private final UiButton toCustom = new UiButton("Nouveau design", () -> customUiEnabled = true);
	private final UiButton prevBox = new UiButton("<", () -> changeBox(-1));
	private final UiButton nextBox = new UiButton(">", () -> changeBox(1));

	private List<List<PokemonInfo>> boxes;
	private int frame;
	private int lastRefresh = -1000;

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
			// On dessine au-dessus de tout (icônes et modèles 3D du PC d'origine inclus).
			g.pose().translate(0.0F, 0.0F, 5000.0F);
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

	private void refreshIfNeeded() {
		frame++;
		if (frame - lastRefresh >= REFRESH_FRAMES) {
			lastRefresh = frame;
			boxes = CobblemonBridge.readBoxes();
		}
		if (boxes != null && !boxes.isEmpty()) {
			currentBox = Math.floorMod(currentBox, boxes.size());
		}
	}

	private void changeBox(int delta) {
		if (boxes != null && !boxes.isEmpty()) {
			currentBox = Math.floorMod(currentBox + delta, boxes.size());
		}
	}

	private void renderCustom(GuiGraphics g, Font font, int mouseX, int mouseY) {
		refreshIfNeeded();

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

		// Ligne de navigation entre les boîtes.
		int navY = y0 + 30;
		int centerX = screen.width / 2;
		prevBox.layout(centerX - 90, navY, 22, 18);
		nextBox.layout(centerX + 68, navY, 22, 18);
		prevBox.render(g, font, mouseX, mouseY);
		nextBox.render(g, font, mouseX, mouseY);
		String boxLabel = boxes == null || boxes.isEmpty()
				? "Boîte -"
				: "Boîte " + (currentBox + 1) + " / " + boxes.size();
		g.drawCenteredString(font, boxLabel, centerX, navY + 5, Theme.TEXT);

		// Dimensions de la grille, adaptées à la taille de l'écran.
		int gridTop = navY + 18 + 8;
		int availH = y1 - 22 - gridTop;
		int slotH = Math.max(26, Math.min(40, (availH - (ROWS - 1) * GAP) / ROWS));
		int slotW = Math.max(40, Math.min(60, (x1 - x0 - 40 - (COLS - 1) * GAP) / COLS));
		int gridW = COLS * slotW + (COLS - 1) * GAP;
		int gridH = ROWS * slotH + (ROWS - 1) * GAP;
		int gx = (screen.width - gridW) / 2;
		int gy = gridTop;

		List<PokemonInfo> slots = boxes == null || boxes.isEmpty() ? null : boxes.get(currentBox);
		PokemonInfo hovered = null;
		for (int r = 0; r < ROWS; r++) {
			for (int c = 0; c < COLS; c++) {
				int sx = gx + c * (slotW + GAP);
				int sy = gy + r * (slotH + GAP);
				int index = r * COLS + c;
				PokemonInfo info = slots != null && index < slots.size() ? slots.get(index) : null;

				g.fill(sx, sy, sx + slotW, sy + slotH, Theme.SLOT);
				Theme.outline(g, sx, sy, slotW, slotH, info != null && info.shiny() ? GOLD : Theme.SLOT_BORDER);
				if (info == null) {
					continue;
				}
				// Nom en haut à gauche (réduit si trop long), étincelle shiny en haut à droite.
				float nameScale = 0.85F;
				int nameRoom = slotW - 8 - (info.shiny() ? 13 : 0);
				String name = font.plainSubstrByWidth(info.displayName(), (int) (nameRoom / nameScale));
				drawScaled(g, font, name, sx + 4, sy + 4, nameScale, Theme.TEXT);
				if (info.shiny()) {
					drawSparkle(g, sx + slotW - 10, sy + 4);
				}
				// Bas de la case : numéro de Pokédex à gauche, niveau à droite.
				float smallScale = 0.7F;
				int bottomY = sy + slotH - 4 - (int) Math.ceil(font.lineHeight * smallScale);
				drawScaled(g, font, info.dexLabel(), sx + 4, bottomY, smallScale, Theme.MUTED);
				String level = "Nv." + info.level();
				int levelX = sx + slotW - 4 - (int) Math.ceil(font.width(level) * smallScale);
				drawScaled(g, font, level, levelX, bottomY, smallScale, Theme.MUTED);
				if (mouseX >= sx && mouseX < sx + slotW && mouseY >= sy && mouseY < sy + slotH) {
					hovered = info;
				}
			}
		}

		if (slots == null) {
			String msg = CobblemonBridge.lastError != null ? CobblemonBridge.lastError : "Chargement du PC...";
			g.drawCenteredString(font, msg, centerX, gy + gridH / 2 - 4, Theme.MUTED);
		}
		g.drawCenteredString(font,
				"Lecture seule : rien n'est envoyé au serveur. Molette ou < > pour changer de boîte.",
				centerX, y1 - 16, Theme.MUTED);

		if (hovered != null) {
			renderTooltip(g, font, hovered, mouseX, mouseY);
		}
	}

	/** Texte réduit (échelle < 1), dessiné à la position (x, y) en pixels de l'écran. */
	private static void drawScaled(GuiGraphics g, Font font, String text, int x, int y, float scale, int color) {
		g.pose().pushPose();
		g.pose().translate((float) x, (float) y, 0.0F);
		g.pose().scale(scale, scale, 1.0F);
		g.drawString(font, text, 0, 0, color, false);
		g.pose().popPose();
	}

	/** Petite étincelle dorée (comme sur les shiny) : une grande de 7x7 et une petite de 3x3. */
	private static void drawSparkle(GuiGraphics g, int x, int y) {
		int light = 0xFFFFF3B0;
		// grande étincelle : branches verticale et horizontale + centre
		g.fill(x + 3, y, x + 4, y + 7, GOLD);
		g.fill(x, y + 3, x + 7, y + 4, GOLD);
		g.fill(x + 2, y + 2, x + 5, y + 5, GOLD);
		g.fill(x + 3, y + 3, x + 4, y + 4, light);
		// petite étincelle en bas à gauche
		g.fill(x - 3, y + 7, x - 2, y + 10, GOLD);
		g.fill(x - 4, y + 8, x - 1, y + 9, GOLD);
	}

	private void renderTooltip(GuiGraphics g, Font font, PokemonInfo info, int mouseX, int mouseY) {
		String title = info.nickname() != null && !info.nickname().isBlank()
				? info.nickname() + " (" + info.species() + ")"
				: info.species();
		String[] lines = {
				title,
				"Niveau " + info.level() + "   " + info.dexLabel(),
				info.shiny() ? "Shiny" : null,
				info.ball() != null ? "Pokéball : " + info.ball() : null
		};
		int width = 0;
		int count = 0;
		for (String line : lines) {
			if (line != null) {
				width = Math.max(width, font.width(line));
				count++;
			}
		}
		int h = count * 11 + 6;
		int w = width + 10;
		int tx = Math.min(mouseX + 10, screen.width - w - 2);
		int ty = Math.min(mouseY + 10, screen.height - h - 2);
		g.fill(tx, ty, tx + w, ty + h, Theme.HEADER);
		Theme.outline(g, tx, ty, w, h, info.shiny() ? GOLD : Theme.ACCENT);
		int y = ty + 4;
		for (String line : lines) {
			if (line != null) {
				g.drawString(font, line, tx + 5, y, Theme.TEXT, false);
				y += 11;
			}
		}
	}

	/** @return true si le clic est consommé (et ne doit donc pas atteindre le PC d'origine). */
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		if (button == 0) {
			UiButton toggle = customUiEnabled ? toOriginal : toCustom;
			if (toggle.contains(mouseX, mouseY)) {
				toggle.click();
				return true;
			}
			if (customUiEnabled) {
				if (prevBox.contains(mouseX, mouseY)) {
					prevBox.click();
					return true;
				}
				if (nextBox.contains(mouseX, mouseY)) {
					nextBox.click();
					return true;
				}
			}
		}
		return customUiEnabled;
	}

	/** @return true si la molette est consommée (changement de boîte). */
	public boolean mouseScrolled(double vertical) {
		if (!customUiEnabled) {
			return false;
		}
		if (vertical > 0) {
			changeBox(-1);
		} else if (vertical < 0) {
			changeBox(1);
		}
		return true;
	}
}
