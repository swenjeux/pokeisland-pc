package fr.pokeisland.pcui.client;

import fr.pokeisland.pcui.PokeIslandPcUi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Couche dessinée par-dessus le PC de Cobblemon.
 *
 * Le PC d'origine reste l'écran réellement ouvert (il gère les paquets, la fermeture, etc.) :
 * on se contente de le recouvrir avec notre interface et de bloquer ses clics tant que
 * la nouvelle interface est active. Le bouton « Interface d'origine » retire simplement la couche.
 *
 * Version 0.3 : PC + équipe. Un clic sur un Pokémon du PC l'envoie dans l'équipe,
 * un clic sur un Pokémon de l'équipe l'envoie dans la boîte affichée.
 */
public class PcOverlay {
	private static final int GOLD = 0xFFFFD54F;
	private static final int REFRESH_FRAMES = 10;
	private static final int COLS = 6;
	private static final int ROWS = 5;
	private static final int GAP = 4;
	private static final int PARTY_SIZE = 6;
	private static final int PARTY_GAP = 16;
	private static final long STATUS_MS = 3000L;
	private static final long COOLDOWN_MS = 400L;

	/** Mémorisés pendant la session. */
	private static boolean customUiEnabled = true;
	private static int currentBox = 0;

	private final Screen screen;
	private final UiButton toOriginal = new UiButton("Interface d'origine", () -> customUiEnabled = false);
	private final UiButton toCustom = new UiButton("Nouveau design", () -> customUiEnabled = true);
	private final UiButton prevBox = new UiButton("<", () -> changeBox(-1));
	private final UiButton nextBox = new UiButton(">", () -> changeBox(1));

	private List<List<PokemonInfo>> boxes;
	private List<PokemonInfo> party;
	private int frame;
	private int lastRefresh = -1000;

	private String status;
	private long statusUntil;
	private long busyUntil;

	// Mise en page de la dernière image dessinée (sert aussi à retrouver la case cliquée).
	private int gridX;
	private int gridY;
	private int slotW;
	private int slotH;
	private int partyX;
	private int partySlotH;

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
			party = CobblemonBridge.readParty();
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

	private void setStatus(String message) {
		status = message;
		statusUntil = System.currentTimeMillis() + STATUS_MS;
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
		if (status != null && System.currentTimeMillis() < statusUntil) {
			g.drawCenteredString(font, status, screen.width / 2, y0 + 8, GOLD);
		}

		toOriginal.layout(x1 - 138, y0 + 3, 130, 18);
		toOriginal.render(g, font, mouseX, mouseY);

		// Dimensions : équipe à gauche, grille du PC à droite, adaptées à la taille de l'écran.
		int navY = y0 + 30;
		int gridTop = navY + 18 + 8;
		int availH = y1 - 12 - gridTop;
		int availW = x1 - x0 - 40;
		slotH = Math.max(26, Math.min(40, (availH - (ROWS - 1) * GAP) / ROWS));
		slotW = Math.max(40, Math.min(70, (availW - PARTY_GAP - (COLS - 1) * GAP) / (COLS + 1)));
		int gridW = COLS * slotW + (COLS - 1) * GAP;
		int gridH = ROWS * slotH + (ROWS - 1) * GAP;
		partySlotH = (gridH - (PARTY_SIZE - 1) * GAP) / PARTY_SIZE;
		int totalW = slotW + PARTY_GAP + gridW;
		partyX = (screen.width - totalW) / 2;
		gridX = partyX + slotW + PARTY_GAP;
		gridY = gridTop;

		// Navigation entre les boîtes, centrée au-dessus de la grille.
		int centerX = gridX + gridW / 2;
		prevBox.layout(centerX - 90, navY, 22, 18);
		nextBox.layout(centerX + 68, navY, 22, 18);
		prevBox.render(g, font, mouseX, mouseY);
		nextBox.render(g, font, mouseX, mouseY);
		String boxLabel = boxes == null || boxes.isEmpty()
				? "Boîte -"
				: "Boîte " + (currentBox + 1) + " / " + boxes.size();
		g.drawCenteredString(font, boxLabel, centerX, navY + 5, Theme.TEXT);
		g.drawString(font, "Équipe", partyX, navY + 5, Theme.TEXT, false);

		PokemonInfo hovered = null;
		boolean hoveredInParty = false;

		// Équipe (6 cases en colonne).
		for (int i = 0; i < PARTY_SIZE; i++) {
			int sy = gridY + i * (partySlotH + GAP);
			PokemonInfo info = party != null && i < party.size() ? party.get(i) : null;
			drawCell(g, font, info, partyX, sy, slotW, partySlotH);
			if (info != null && inside(mouseX, mouseY, partyX, sy, slotW, partySlotH)) {
				hovered = info;
				hoveredInParty = true;
			}
		}

		// Boîte du PC (6 colonnes x 5 lignes).
		List<PokemonInfo> slots = boxes == null || boxes.isEmpty() ? null : boxes.get(currentBox);
		for (int r = 0; r < ROWS; r++) {
			for (int c = 0; c < COLS; c++) {
				int sx = gridX + c * (slotW + GAP);
				int sy = gridY + r * (slotH + GAP);
				int index = r * COLS + c;
				PokemonInfo info = slots != null && index < slots.size() ? slots.get(index) : null;
				drawCell(g, font, info, sx, sy, slotW, slotH);
				if (info != null && inside(mouseX, mouseY, sx, sy, slotW, slotH)) {
					hovered = info;
					hoveredInParty = false;
				}
			}
		}

		if (slots == null) {
			String msg = CobblemonBridge.lastError != null ? CobblemonBridge.lastError : "Chargement du PC...";
			g.drawCenteredString(font, msg, centerX, gridY + gridH / 2 - 4, Theme.MUTED);
		}

		if (hovered != null) {
			renderTooltip(g, font, hovered, hoveredInParty, mouseX, mouseY);
		}
	}

	private static boolean inside(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	/** Dessine une case (vide ou avec un Pokémon). */
	private void drawCell(GuiGraphics g, Font font, PokemonInfo info, int sx, int sy, int w, int h) {
		g.fill(sx, sy, sx + w, sy + h, Theme.SLOT);
		if (info == null) {
			Theme.outline(g, sx, sy, w, h, Theme.SLOT_BORDER);
			return;
		}
		// Cadre : couleur de la catégorie (double trait), sinon doré si shiny, sinon normal.
		if (info.category() != Category.NONE) {
			Theme.outline(g, sx, sy, w, h, info.category().color);
			Theme.outline(g, sx + 1, sy + 1, w - 2, h - 2, info.category().color);
		} else {
			Theme.outline(g, sx, sy, w, h, info.shiny() ? GOLD : Theme.SLOT_BORDER);
		}
		// Haut : nom (réduit si trop long), étincelle shiny à droite.
		float nameScale = 0.85F;
		int nameRoom = w - 8 - (info.shiny() ? 12 : 0);
		String name = font.plainSubstrByWidth(info.displayName(), (int) (nameRoom / nameScale));
		drawScaled(g, font, name, sx + 4, sy + 4, nameScale, Theme.TEXT);
		if (info.shiny()) {
			drawSparkle(g, sx + w - 10, sy + 4);
		}
		// Milieu : nom de la catégorie (si la case est assez haute), dans la couleur du cadre.
		if (info.category() != Category.NONE && h >= 34) {
			drawScaled(g, font, info.category().label, sx + 4, sy + 14, 0.6F, info.category().color);
		}
		// Bas : icône de Pokéball, badge du numéro de Pokédex, niveau à droite.
		float small = 0.65F;
		int rowTop = sy + h - 3 - 9;
		drawBall(g, info.ballId(), sx + 3, rowTop);
		String dex = info.dexLabel();
		int badgeX = sx + 3 + 9 + 2;
		int badgeW = (int) Math.ceil(font.width(dex) * small) + 4;
		g.fill(badgeX, rowTop + 1, badgeX + badgeW, rowTop + 8, Theme.HEADER);
		Theme.outline(g, badgeX, rowTop + 1, badgeW, 7, Theme.BORDER);
		drawScaled(g, font, dex, badgeX + 2, rowTop + 2, small, Theme.TEXT);
		String level = "Nv." + info.level();
		int levelX = sx + w - 3 - (int) Math.ceil(font.width(level) * small);
		drawScaled(g, font, level, levelX, rowTop + 2, small, Theme.MUTED);
	}

	/** Texte réduit (échelle < 1), dessiné à la position (x, y) en pixels de l'écran. */
	private static void drawScaled(GuiGraphics g, Font font, String text, int x, int y, float scale, int color) {
		g.pose().pushPose();
		g.pose().translate((float) x, (float) y, 0.0F);
		g.pose().scale(scale, scale, 1.0F);
		g.drawString(font, text, 0, 0, color, false);
		g.pose().popPose();
	}

	private static final Map<String, ItemStack> BALL_STACKS = new HashMap<>();

	private static ItemStack findBallStack(String id) {
		try {
			ResourceLocation location = ResourceLocation.tryParse(id);
			if (location == null) {
				return ItemStack.EMPTY;
			}
			Item item = BuiltInRegistries.ITEM.get(location);
			return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
		} catch (RuntimeException e) {
			return ItemStack.EMPTY;
		}
	}

	/** Icône de la Pokéball (l'objet du jeu réduit à 9 pixels), ou une mini-ball dessinée si introuvable. */
	private static void drawBall(GuiGraphics g, String ballId, int x, int y) {
		ItemStack stack = ballId == null ? ItemStack.EMPTY : BALL_STACKS.computeIfAbsent(ballId, PcOverlay::findBallStack);
		if (stack.isEmpty()) {
			g.fill(x + 1, y, x + 8, y + 4, 0xFFE53935);
			g.fill(x + 1, y + 4, x + 8, y + 8, 0xFFFFFFFF);
			g.fill(x + 1, y + 4, x + 8, y + 5, 0xFF222222);
			return;
		}
		g.pose().pushPose();
		g.pose().translate((float) x, (float) y, 0.0F);
		g.pose().scale(0.5625F, 0.5625F, 1.0F);
		g.renderItem(stack, 0, 0);
		g.pose().popPose();
	}

	/** Petite étincelle dorée (comme sur les shiny) : une grande de 7x7 et une petite de 3x3. */
	private static void drawSparkle(GuiGraphics g, int x, int y) {
		int light = 0xFFFFF3B0;
		g.fill(x + 3, y, x + 4, y + 7, GOLD);
		g.fill(x, y + 3, x + 7, y + 4, GOLD);
		g.fill(x + 2, y + 2, x + 5, y + 5, GOLD);
		g.fill(x + 3, y + 3, x + 4, y + 4, light);
		g.fill(x - 3, y + 7, x - 2, y + 10, GOLD);
		g.fill(x - 4, y + 8, x - 1, y + 9, GOLD);
	}

	private void renderTooltip(GuiGraphics g, Font font, PokemonInfo info, boolean inParty, int mouseX, int mouseY) {
		String title = info.nickname() != null && !info.nickname().isBlank()
				? info.nickname() + " (" + info.species() + ")"
				: info.species();
		List<String> lines = new ArrayList<>();
		List<Integer> colors = new ArrayList<>();
		lines.add(title);
		colors.add(Theme.TEXT);
		lines.add("Niveau " + info.level() + "   " + info.dexLabel());
		colors.add(Theme.TEXT);
		if (info.shiny()) {
			lines.add("Shiny");
			colors.add(GOLD);
		}
		if (info.category() != Category.NONE) {
			lines.add("Catégorie : " + info.category().label);
			colors.add(info.category().color);
		}
		if (info.ball() != null) {
			lines.add("Pokéball : " + info.ball());
			colors.add(Theme.TEXT);
		}
		lines.add(inParty ? "Clic : envoyer dans la boîte" : "Clic : envoyer dans l'équipe");
		colors.add(Theme.ACCENT);
		if (Screen.hasShiftDown()) {
			// Détails techniques (utiles pour repérer comment le serveur identifie fusions et événements).
			for (String part : info.debug().split(" \\| ")) {
				lines.add(font.plainSubstrByWidth(part, 300));
				colors.add(Theme.MUTED);
			}
		} else {
			lines.add("Maj : détails techniques");
			colors.add(Theme.MUTED);
		}

		int width = 0;
		for (String line : lines) {
			width = Math.max(width, font.width(line));
		}
		int h = lines.size() * 11 + 6;
		int w = width + 10;
		int tx = Math.min(mouseX + 10, screen.width - w - 2);
		int ty = Math.min(mouseY + 10, screen.height - h - 2);

		// L'infobulle est remontée au-dessus des icônes de Pokéball (objets 3D) des cases.
		g.pose().pushPose();
		g.pose().translate(0.0F, 0.0F, 1000.0F);
		g.fill(tx, ty, tx + w, ty + h, Theme.HEADER);
		Theme.outline(g, tx, ty, w, h,
				info.category() != Category.NONE ? info.category().color : (info.shiny() ? GOLD : Theme.ACCENT));
		int y = ty + 4;
		for (int i = 0; i < lines.size(); i++) {
			g.drawString(font, lines.get(i), tx + 5, y, colors.get(i), false);
			y += 11;
		}
		g.pose().popPose();
	}

	// ------------------------------------------------------------------ clics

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
				handleSlotClick(mouseX, mouseY);
			}
		}
		return customUiEnabled;
	}

	private void handleSlotClick(double mouseX, double mouseY) {
		for (int i = 0; i < PARTY_SIZE; i++) {
			int sy = gridY + i * (partySlotH + GAP);
			if (inside(mouseX, mouseY, partyX, sy, slotW, partySlotH)) {
				partyClicked(i);
				return;
			}
		}
		for (int r = 0; r < ROWS; r++) {
			for (int c = 0; c < COLS; c++) {
				int sx = gridX + c * (slotW + GAP);
				int sy = gridY + r * (slotH + GAP);
				if (inside(mouseX, mouseY, sx, sy, slotW, slotH)) {
					pcClicked(r * COLS + c);
					return;
				}
			}
		}
	}

	/** Clic sur un Pokémon du PC : il part dans la première place libre de l'équipe. */
	private void pcClicked(int index) {
		if (boxes == null || boxes.isEmpty() || party == null) {
			setStatus("Données pas encore chargées.");
			return;
		}
		List<PokemonInfo> slots = boxes.get(currentBox);
		PokemonInfo info = index < slots.size() ? slots.get(index) : null;
		if (info == null) {
			return;
		}
		if (info.uuid() == null) {
			setStatus("Ce Pokémon n'a pas pu être lu.");
			return;
		}
		int free = firstFree(party, PARTY_SIZE);
		if (free < 0) {
			setStatus("Ton équipe est pleine.");
			return;
		}
		if (!canSend()) {
			return;
		}
		String error = CobblemonBridge.moveToParty(info.uuid(), currentBox, index, free);
		afterSend(error, info.displayName() + " envoyé dans l'équipe");
	}

	/** Clic sur un Pokémon de l'équipe : il part dans la première place libre de la boîte affichée. */
	private void partyClicked(int index) {
		if (boxes == null || boxes.isEmpty() || party == null) {
			setStatus("Données pas encore chargées.");
			return;
		}
		PokemonInfo info = index < party.size() ? party.get(index) : null;
		if (info == null) {
			return;
		}
		if (info.uuid() == null) {
			setStatus("Ce Pokémon n'a pas pu être lu.");
			return;
		}
		int count = 0;
		for (PokemonInfo p : party) {
			if (p != null) {
				count++;
			}
		}
		if (count <= 1) {
			setStatus("Garde au moins un Pokémon dans ton équipe.");
			return;
		}
		int free = firstFree(boxes.get(currentBox), COLS * ROWS);
		if (free < 0) {
			setStatus("Cette boîte est pleine : change de boîte.");
			return;
		}
		if (!canSend()) {
			return;
		}
		String error = CobblemonBridge.moveToPc(info.uuid(), index, currentBox, free);
		afterSend(error, info.displayName() + " envoyé dans la boîte " + (currentBox + 1));
	}

	/** Première case libre parmi les {@code size} premières, ou -1. */
	private static int firstFree(List<PokemonInfo> slots, int size) {
		for (int i = 0; i < size; i++) {
			if (i >= slots.size() || slots.get(i) == null) {
				return i;
			}
		}
		return -1;
	}

	/** Évite d'envoyer plusieurs ordres d'affilée avant que le serveur ait répondu. */
	private boolean canSend() {
		long now = System.currentTimeMillis();
		if (now < busyUntil) {
			return false;
		}
		busyUntil = now + COOLDOWN_MS;
		return true;
	}

	private void afterSend(String error, String successMessage) {
		setStatus(error != null ? error : successMessage);
		lastRefresh = frame - 1000;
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
