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
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Couche dessinée par-dessus le PC de Cobblemon.
 *
 * Le PC d'origine reste l'écran réellement ouvert (il gère les paquets, la fermeture, etc.) :
 * on se contente de le recouvrir avec notre interface et de bloquer ses clics tant que
 * la nouvelle interface est active. Le bouton « Interface d'origine » retire simplement la couche.
 *
 * Version 0.5 : équipe à gauche, boîte du PC au centre, détails à droite, déplacements par glisser-déposer
 * OU par clic puis clic, bouton « Copier diagnostic », noms d'événements en couleur.
 * Version 0.6 : recherche (nom, type, Pokéball, niveau...) et filtres (shiny, catégorie, Pokéball).
 * Version 0.7 : modèles 3D des Pokémon dans les cases et le panneau de détails, recherche avec saut automatique.
 */
public class PcOverlay {
	private static final int GOLD = 0xFFFFD54F;
	private static final int REFRESH_FRAMES = 10;
	private static final int COLS = 6;
	private static final int ROWS = 5;
	private static final int GAP = 4;
	private static final int PARTY_SIZE = 6;
	private static final int PARTY_GAP = 16;
	private static final int DETAIL_W = 170;
	private static final int DRAG_THRESHOLD = 4;
	private static final long STATUS_MS = 4000L;
	private static final long ERROR_MS = 9000L;
	private static final long COOLDOWN_MS = 400L;

	/** Mémorisés pendant la session. */
	private static boolean customUiEnabled = true;
	private static int currentBox = 0;

	/** Pokémon pris à la souris : d'où il vient. */
	private record DragSource(boolean inParty, int index, int box, PokemonInfo info) {
		boolean sameCell(DragSource other) {
			return other != null && inParty == other.inParty && index == other.index && (inParty || box == other.box);
		}
	}

	private final Screen screen;
	private final UiButton toOriginal = new UiButton("Interface d'origine", () -> customUiEnabled = false);
	private final UiButton toCustom = new UiButton("Nouveau design", () -> customUiEnabled = true);
	private final UiButton prevBox = new UiButton("<", () -> changeBox(-1));
	private final UiButton nextBox = new UiButton(">", () -> changeBox(1));
	private final UiButton diagButton = new UiButton("Copier diagnostic", this::copyDiagnostic);
	private final UiButton modelButton = new UiButton("Modèles", ModelRenderer::toggle);
	private final UiButton shinyButton = new UiButton("Shiny", PcFilter::toggleShiny);
	private final UiButton categoryButton = new UiButton("Catégorie", PcFilter::cycleCategory);
	private final UiButton ballButton = new UiButton("Pokéball", () -> PcFilter.cycleBall(allBalls()));
	private final UiButton clearButton = new UiButton("Effacer", PcFilter::clear);
	private final UiButton nextResult = new UiButton("Suivant", this::jumpToNextResultBox);

	// Recherche : position du champ, focus clavier et nombre de résultats par boîte.
	private boolean searchFocused;
	private int searchX;
	private int searchY;
	private int searchW;
	private int[] boxMatches = new int[0];
	private int matchTotal;
	private int countedVersion = -1;

	private List<List<PokemonInfo>> boxes;
	private List<PokemonInfo> party;
	private int frame;
	private int lastRefresh = -1000;

	private String status;
	private boolean statusError;
	private long statusUntil;
	private long busyUntil;

	// Glisser-déposer, clic puis clic, et sélection.
	private DragSource dragSource;
	private boolean leftDown;
	private boolean dragging;
	private int pressX;
	private int pressY;
	/** Pokémon « en main » (mode clic puis clic). */
	private DragSource carried;
	private UUID selectedUuid;

	// Détails du Pokémon affiché (relus de temps en temps, car les EV changent).
	private Details details;
	private UUID detailsFor;
	private int detailsFrame;

	// Mise en page de la dernière image dessinée (sert aussi à retrouver la case visée).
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
			boxes = CobblemonBridge.readBoxes(screen);
			party = CobblemonBridge.readParty(screen);
			recount();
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
		statusError = false;
		statusUntil = System.currentTimeMillis() + STATUS_MS;
	}

	private void setError(String message) {
		status = message;
		statusError = true;
		statusUntil = System.currentTimeMillis() + ERROR_MS;
	}

	private void copyDiagnostic() {
		try {
			String text = CobblemonBridge.diagnostic(screen, findSelected());
			Minecraft.getInstance().keyboardHandler.setClipboard(text);
			setStatus("Diagnostic copié : colle-le dans la conversation (Ctrl+V).");
		} catch (RuntimeException e) {
			PokeIslandPcUi.LOGGER.error("[PokéIsland PC UI] Diagnostic impossible", e);
			setError("Diagnostic impossible (voir logs/latest.log).");
		}
	}

	private PokemonInfo partyAt(int i) {
		return party != null && i >= 0 && i < party.size() ? party.get(i) : null;
	}

	private PokemonInfo pcAt(int box, int i) {
		if (boxes == null || box < 0 || box >= boxes.size()) {
			return null;
		}
		List<PokemonInfo> slots = boxes.get(box);
		return i >= 0 && i < slots.size() ? slots.get(i) : null;
	}

	/** Retrouve le Pokémon sélectionné (équipe ou n'importe quelle boîte), ou null. */
	private PokemonInfo findSelected() {
		if (selectedUuid == null) {
			return null;
		}
		if (party != null) {
			for (PokemonInfo p : party) {
				if (p != null && selectedUuid.equals(p.uuid())) {
					return p;
				}
			}
		}
		if (boxes != null) {
			for (List<PokemonInfo> box : boxes) {
				for (PokemonInfo p : box) {
					if (p != null && selectedUuid.equals(p.uuid())) {
						return p;
					}
				}
			}
		}
		return null;
	}

	private void renderCustom(GuiGraphics g, Font font, int mouseX, int mouseY) {
		refreshIfNeeded();
		if (countedVersion != PcFilter.version()) {
			recount();
			autoJump();
		}

		// Le glissement commence quand la souris s'éloigne de quelques pixels, bouton enfoncé.
		if (dragSource != null && leftDown && !dragging
				&& Math.abs(mouseX - pressX) + Math.abs(mouseY - pressY) > DRAG_THRESHOLD) {
			dragging = true;
		}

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
		diagButton.layout(x1 - 138 - 8 - 112, y0 + 3, 112, 18);
		diagButton.render(g, font, mouseX, mouseY);
		modelButton.setLabel(ModelRenderer.enabled() ? "Modèles : oui" : "Modèles : non");
		modelButton.setActive(ModelRenderer.enabled());
		modelButton.layout(x1 - 138 - 8 - 112 - 8 - 94, y0 + 3, 94, 18);
		modelButton.render(g, font, mouseX, mouseY);
		if (status != null && System.currentTimeMillis() < statusUntil) {
			int room = Math.max(40, x1 - 138 - 8 - 112 - 8 - 94 - 8 - (x0 + 110));
			String shown = font.plainSubstrByWidth(status, room);
			g.drawString(font, shown, x0 + 110, y0 + 8, statusError ? 0xFFFF8A80 : GOLD, false);
		}

		// Dimensions : équipe à gauche, grille du PC au centre, détails à droite.
		int filterY = y0 + 28;
		renderFilterRow(g, font, mouseX, mouseY, x0 + 10, filterY, x1 - 10);
		int navY = filterY + 18 + 6;
		int gridTop = navY + 18 + 8;
		int availH = y1 - 12 - gridTop;
		int availW = x1 - x0 - 40;
		slotH = Math.max(26, Math.min(40, (availH - (ROWS - 1) * GAP) / ROWS));
		slotW = Math.max(36, Math.min(70,
				(availW - 2 * PARTY_GAP - DETAIL_W - (COLS - 1) * GAP) / (COLS + 1)));
		int gridW = COLS * slotW + (COLS - 1) * GAP;
		int gridH = ROWS * slotH + (ROWS - 1) * GAP;
		partySlotH = (gridH - (PARTY_SIZE - 1) * GAP) / PARTY_SIZE;
		int totalW = slotW + PARTY_GAP + gridW + PARTY_GAP + DETAIL_W;
		partyX = (screen.width - totalW) / 2;
		gridX = partyX + slotW + PARTY_GAP;
		gridY = gridTop;
		int detailX = gridX + gridW + PARTY_GAP;

		// Navigation entre les boîtes, centrée au-dessus de la grille.
		int centerX = gridX + gridW / 2;
		prevBox.layout(centerX - 90, navY, 22, 18);
		nextBox.layout(centerX + 68, navY, 22, 18);
		prevBox.render(g, font, mouseX, mouseY);
		nextBox.render(g, font, mouseX, mouseY);
		String boxLabel = boxes == null || boxes.isEmpty()
				? "Boîte -"
				: "Boîte " + (currentBox + 1) + " / " + boxes.size()
				+ (PcFilter.isActive() && currentBox < boxMatches.length ? " (" + boxMatches[currentBox] + ")" : "");
		g.drawCenteredString(font, boxLabel, centerX, navY + 5, Theme.TEXT);
		g.drawString(font, party == null ? "Équipe (illisible)" : "Équipe", partyX, navY + 5,
				party == null ? 0xFFFF8A80 : Theme.TEXT, false);
		g.drawString(font, "Détails", detailX, navY + 5, Theme.TEXT, false);

		PokemonInfo hovered = null;
		boolean hoveredInParty = false;
		boolean placing = dragging || carried != null;
		int dropParty = placing ? partyIndexAt(mouseX, mouseY) : -1;
		int dropPc = placing ? pcIndexAt(mouseX, mouseY) : -1;

		// Équipe (6 cases en colonne).
		for (int i = 0; i < PARTY_SIZE; i++) {
			int sy = gridY + i * (partySlotH + GAP);
			PokemonInfo info = partyAt(i);
			drawCell(g, font, info, partyX, sy, slotW, partySlotH);
			dimIfFiltered(g, info, partyX, sy, slotW, partySlotH);
			markCell(g, info, isSource(true, i, -1), dropParty == i, partyX, sy, slotW, partySlotH);
			if (info != null && inside(mouseX, mouseY, partyX, sy, slotW, partySlotH)) {
				hovered = info;
				hoveredInParty = true;
			}
		}

		// Boîte du PC (6 colonnes x 5 lignes).
		for (int r = 0; r < ROWS; r++) {
			for (int c = 0; c < COLS; c++) {
				int sx = gridX + c * (slotW + GAP);
				int sy = gridY + r * (slotH + GAP);
				int index = r * COLS + c;
				PokemonInfo info = pcAt(currentBox, index);
				drawCell(g, font, info, sx, sy, slotW, slotH);
				dimIfFiltered(g, info, sx, sy, slotW, slotH);
				markCell(g, info, isSource(false, index, currentBox), dropPc == index, sx, sy, slotW, slotH);
				if (info != null && inside(mouseX, mouseY, sx, sy, slotW, slotH)) {
					hovered = info;
					hoveredInParty = false;
				}
			}
		}

		if (boxes == null || boxes.isEmpty()) {
			String msg = CobblemonBridge.lastError != null ? CobblemonBridge.lastError : "Chargement du PC...";
			g.drawCenteredString(font, msg, centerX, gridY + gridH / 2 - 4, Theme.MUTED);
		}

		// Panneau de droite : le Pokémon survolé, sinon le Pokémon sélectionné.
		PokemonInfo shown = hovered != null ? hovered : findSelected();
		renderDetails(g, font, shown, detailX, gridY, DETAIL_W, gridH);

		DragSource ghost = dragging && dragSource != null ? dragSource : carried;
		if (ghost != null) {
			// Le Pokémon « collé » à la souris.
			g.pose().pushPose();
			g.pose().translate(0.0F, 0.0F, 2000.0F);
			drawCell(g, font, ghost.info(), mouseX - slotW / 2, mouseY - slotH / 2, slotW, slotH);
			g.pose().popPose();
			if (carried != null && !dragging) {
				g.drawCenteredString(font, "Clique sur une case pour le déposer - clic droit : annuler",
						screen.width / 2, y1 - 14, Theme.ACCENT);
			}
		} else if (hovered != null) {
			renderTooltip(g, font, hovered, hoveredInParty, mouseX, mouseY);
		} else if (inside(mouseX, mouseY, searchX, searchY, searchW, 18)) {
			renderHint(g, font, mouseX, mouseY, new String[]{
					"Recherche : nom, type, Pokéball, catégorie, n° de Pokédex",
					"Niveau : min50 (50 ou plus), max20 (20 ou moins), niv35",
					"Plusieurs mots : tous doivent correspondre",
					"Clique ici puis tape. Entrée ou Échap pour finir."});
		}
	}

	// ---------------------------------------------------- recherche et filtres

	private void renderFilterRow(GuiGraphics g, Font font, int mouseX, int mouseY, int left, int y, int right) {
		int gap = 6;
		int[] w = {150, 48, 120, 120, 58, 84};
		int fixed = gap * (w.length - 1);
		int total = fixed;
		for (int v : w) {
			total += v;
		}
		int avail = right - left;
		if (total > avail) {
			float k = (float) (avail - fixed) / (total - fixed);
			for (int i = 0; i < w.length; i++) {
				w[i] = Math.max(30, (int) (w[i] * k));
			}
		}
		int x = left;
		searchX = x;
		searchY = y;
		searchW = w[0];
		drawSearchBox(g, font, x, y, w[0], 18);
		x += w[0] + gap;

		shinyButton.setLabel(fit(font, "Shiny", w[1]));
		shinyButton.setActive(PcFilter.shinyOnly());
		shinyButton.layout(x, y, w[1], 18);
		shinyButton.render(g, font, mouseX, mouseY);
		x += w[1] + gap;

		categoryButton.setLabel(fit(font, "Cat. : " + PcFilter.categoryLabel(), w[2]));
		categoryButton.setActive(PcFilter.categoryActive());
		categoryButton.layout(x, y, w[2], 18);
		categoryButton.render(g, font, mouseX, mouseY);
		x += w[2] + gap;

		ballButton.setLabel(fit(font, "Ball : " + PcFilter.ballLabel(), w[3]));
		ballButton.setActive(PcFilter.ballActive());
		ballButton.layout(x, y, w[3], 18);
		ballButton.render(g, font, mouseX, mouseY);
		x += w[3] + gap;

		if (PcFilter.isActive()) {
			clearButton.setLabel(fit(font, "Effacer", w[4]));
			clearButton.layout(x, y, w[4], 18);
			clearButton.render(g, font, mouseX, mouseY);
			x += w[4] + gap;
			nextResult.setLabel(fit(font, "Suivant (" + matchTotal + ")", w[5]));
			nextResult.layout(x, y, w[5], 18);
			nextResult.render(g, font, mouseX, mouseY);
		}
	}

	private void drawSearchBox(GuiGraphics g, Font font, int x, int y, int w, int h) {
		g.fill(x, y, x + w, y + h, 0xFF101A2E);
		Theme.outline(g, x, y, w, h, searchFocused ? Theme.ACCENT : Theme.BORDER);
		String text = PcFilter.text();
		if (text.isEmpty() && !searchFocused) {
			g.drawString(font, "Rechercher...", x + 5, y + 5, Theme.MUTED, false);
			return;
		}
		String shown = text;
		while (!shown.isEmpty() && font.width(shown) > w - 14) {
			shown = shown.substring(1); // on garde la fin du texte visible
		}
		g.drawString(font, shown, x + 5, y + 5, Theme.TEXT, false);
		if (searchFocused && (System.currentTimeMillis() / 500) % 2 == 0) {
			int caret = x + 5 + font.width(shown);
			g.fill(caret, y + 3, caret + 1, y + h - 3, Theme.TEXT);
		}
	}

	private static String fit(Font font, String text, int width) {
		return font.width(text) <= width - 8 ? text : font.plainSubstrByWidth(text, width - 8);
	}

	private void renderHint(GuiGraphics g, Font font, int mouseX, int mouseY, String[] lines) {
		int width = 0;
		for (String line : lines) {
			width = Math.max(width, font.width(line));
		}
		int w = width + 10;
		int h = lines.length * 11 + 6;
		int tx = Math.min(mouseX + 10, screen.width - w - 2);
		int ty = Math.min(mouseY + 14, screen.height - h - 2);
		g.fill(tx, ty, tx + w, ty + h, Theme.HEADER);
		Theme.outline(g, tx, ty, w, h, Theme.ACCENT);
		for (int i = 0; i < lines.length; i++) {
			g.drawString(font, lines[i], tx + 5, ty + 4 + i * 11, i == 0 ? Theme.TEXT : Theme.MUTED, false);
		}
	}

	/** Grise les Pokémon qui ne correspondent pas à la recherche. */
	private static void dimIfFiltered(GuiGraphics g, PokemonInfo info, int x, int y, int w, int h) {
		if (info != null && PcFilter.isActive() && !PcFilter.matches(info)) {
			g.pose().pushPose();
			g.pose().translate(0.0F, 0.0F, 140.0F);
			try {
				g.fill(x, y, x + w, y + h, 0xBB0E1626);
			} finally {
				g.pose().popPose();
			}
		}
	}

	/** Recompte les résultats de la recherche, boîte par boîte. */
	private void recount() {
		countedVersion = PcFilter.version();
		int n = boxes == null ? 0 : boxes.size();
		boxMatches = new int[n];
		matchTotal = 0;
		if (!PcFilter.isActive() || boxes == null) {
			return;
		}
		for (int b = 0; b < n; b++) {
			for (PokemonInfo p : boxes.get(b)) {
				if (p != null && PcFilter.matches(p)) {
					boxMatches[b]++;
					matchTotal++;
				}
			}
		}
	}

	/** Les Pokéballs présentes dans le PC et l'équipe (pour le bouton « Ball »). */
	private Set<String> allBalls() {
		Set<String> balls = new TreeSet<>();
		if (boxes != null) {
			for (List<PokemonInfo> box : boxes) {
				for (PokemonInfo p : box) {
					if (p != null && p.ball() != null) {
						balls.add(p.ball());
					}
				}
			}
		}
		if (party != null) {
			for (PokemonInfo p : party) {
				if (p != null && p.ball() != null) {
					balls.add(p.ball());
				}
			}
		}
		return balls;
	}

	/** Après une recherche : si la boîte affichée n'a aucun résultat, on saute à la première boîte qui en a. */
	private void autoJump() {
		if (PcFilter.isActive() && matchTotal > 0 && currentBox < boxMatches.length && boxMatches[currentBox] == 0) {
			jumpToNextResultBox();
		}
	}

	/** Va à la prochaine boîte qui contient au moins un résultat. */
	private void jumpToNextResultBox() {
		if (boxes == null || boxes.isEmpty() || matchTotal == 0) {
			setStatus("Aucun résultat dans le PC.");
			return;
		}
		for (int i = 1; i <= boxes.size(); i++) {
			int b = Math.floorMod(currentBox + i, boxes.size());
			if (b < boxMatches.length && boxMatches[b] > 0) {
				currentBox = b;
				return;
			}
		}
	}

	private static boolean inside(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	private int partyIndexAt(double mx, double my) {
		for (int i = 0; i < PARTY_SIZE; i++) {
			if (inside(mx, my, partyX, gridY + i * (partySlotH + GAP), slotW, partySlotH)) {
				return i;
			}
		}
		return -1;
	}

	private int pcIndexAt(double mx, double my) {
		for (int r = 0; r < ROWS; r++) {
			for (int c = 0; c < COLS; c++) {
				if (inside(mx, my, gridX + c * (slotW + GAP), gridY + r * (slotH + GAP), slotW, slotH)) {
					return r * COLS + c;
				}
			}
		}
		return -1;
	}

	/** La case est-elle l'origine du Pokémon en cours de glissement ou « en main » ? */
	private boolean isSource(boolean inParty, int index, int box) {
		DragSource probe = new DragSource(inParty, index, box, null);
		return (dragging && probe.sameCell(dragSource)) || probe.sameCell(carried);
	}

	/** Surbrillance : case sélectionnée, case d'origine d'un glissement (assombrie), case visée. */
	private void markCell(GuiGraphics g, PokemonInfo info, boolean isDragSource, boolean isDropTarget,
						  int sx, int sy, int w, int h) {
		g.pose().pushPose();
		g.pose().translate(0.0F, 0.0F, 140.0F); // au-dessus des modèles 3D et des textes
		try {
			if (isDragSource) {
				g.fill(sx, sy, sx + w, sy + h, 0xA0000000);
			}
			if (isDropTarget) {
				Theme.outline(g, sx - 1, sy - 1, w + 2, h + 2, Theme.ACCENT);
				Theme.outline(g, sx, sy, w, h, Theme.ACCENT);
			} else if (info != null && selectedUuid != null && selectedUuid.equals(info.uuid())) {
				Theme.outline(g, sx - 1, sy - 1, w + 2, h + 2, Theme.TEXT);
			}
		} finally {
			g.pose().popPose();
		}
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
		// Modèle 3D du Pokémon (z + 60), puis les textes et icônes par-dessus (z + 120).
		boolean model = ModelRenderer.draw(g, info, info.uuid() != null ? info.uuid() : info, sx, sy, w, h);
		g.pose().pushPose();
		g.pose().translate(0.0F, 0.0F, 120.0F);
		try {
			if (model) {
				drawCellOverlay(g, font, info, sx, sy, w, h);
			} else {
				drawCellText(g, font, info, sx, sy, w, h);
			}
		} finally {
			g.pose().popPose();
		}
	}

	/** Infos par-dessus le modèle 3D : niveau en haut à gauche, étincelle shiny, catégorie, Pokéball et Pokédex en bas. */
	private void drawCellOverlay(GuiGraphics g, Font font, PokemonInfo info, int sx, int sy, int w, int h) {
		drawScaledShadow(g, font, "N." + info.level(), sx + 4, sy + 4, 0.75F, Theme.TEXT);
		if (info.shiny()) {
			drawSparkle(g, sx + w - 10, sy + 4);
		}
		float small = 0.65F;
		int rowTop = sy + h - 3 - 9;
		if (info.category() != Category.NONE && h >= 30) {
			drawScaledShadow(g, font, info.category().label, sx + 4, rowTop - 8, 0.65F, info.category().color);
		}
		drawBall(g, info.ballId(), sx + 3, rowTop);
		String dex = info.dexLabel();
		int badgeX = sx + 3 + 9 + 2;
		int badgeW = (int) Math.ceil(font.width(dex) * small) + 4;
		g.fill(badgeX, rowTop + 1, badgeX + badgeW, rowTop + 8, Theme.HEADER);
		Theme.outline(g, badgeX, rowTop + 1, badgeW, 7, Theme.BORDER);
		drawScaled(g, font, dex, badgeX + 2, rowTop + 2, small, Theme.TEXT);
	}

	/** Version texte d'une case (sans modèle 3D) : nom, catégorie, Pokéball, Pokédex, niveau. */
	private void drawCellText(GuiGraphics g, Font font, PokemonInfo info, int sx, int sy, int w, int h) {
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

	private void renderDetails(GuiGraphics g, Font font, PokemonInfo info, int x, int y, int w, int h) {
		g.fill(x, y, x + w, y + h, Theme.SLOT);
		Theme.outline(g, x, y, w, h, Theme.SLOT_BORDER);
		if (info == null) {
			drawScaled(g, font, "Survole ou clique un Pokémon", x + 10, y + h / 2 - 4, 0.8F, Theme.MUTED);
			return;
		}
		if (info.uuid() == null || !info.uuid().equals(detailsFor) || frame - detailsFrame >= REFRESH_FRAMES) {
			details = CobblemonBridge.readDetails(info.handle());
			detailsFor = info.uuid();
			detailsFrame = frame;
		}
		// Modèle 3D à droite (z + 60) ; tout le texte est dessiné par-dessus (z + 120).
		ModelRenderer.draw(g, info, "details", x + w - 78, y + 16, 74, 70);
		g.pose().pushPose();
		g.pose().translate(0.0F, 0.0F, 120.0F);
		try {
			renderDetailsText(g, font, info, details, x, y, w, h);
		} finally {
			g.pose().popPose();
		}
	}

	private void renderDetailsText(GuiGraphics g, Font font, PokemonInfo info, Details d, int x, int y, int w, int h) {
		int left = x + 8;
		int bottom = y + h - 4;
		int cy = y + 6;

		// Nom + étincelle shiny.
		String name = font.plainSubstrByWidth(info.displayName(), w - 30);
		g.drawString(font, name, left, cy, Theme.TEXT, false);
		if (info.shiny()) {
			drawSparkle(g, x + w - 14, cy);
		}
		cy += 12;

		cy = line(g, font, "Niv. " + info.level() + "   " + info.dexLabel() + "   " + d.gender(), left, cy, Theme.MUTED);
		cy = line(g, font, "Type : " + d.types(), left, cy, Theme.TEXT);
		if (info.category() != Category.NONE) {
			cy = line(g, font, "Catégorie : " + info.category().label, left, cy, info.category().color);
		}
		cy = line(g, font, "Nature : " + d.nature(), left, cy, Theme.TEXT);
		cy = line(g, font, "Talent : " + d.ability(), left, cy, Theme.TEXT);
		cy = line(g, font, "Objet : " + d.heldItem(), left, cy, Theme.TEXT);
		if (info.ball() != null) {
			cy = line(g, font, "Pokéball : " + info.ball(), left, cy, Theme.TEXT);
		}
		cy += 3;

		// Tableau des IV / EV.
		int ivX = x + 52;
		int evX = x + 112;
		drawScaled(g, font, "Stat", left, cy, 0.8F, Theme.MUTED);
		drawScaled(g, font, "IV", ivX, cy, 0.8F, Theme.MUTED);
		drawScaled(g, font, "EV", evX, cy, 0.8F, Theme.MUTED);
		cy += 9;
		int ivTotal = 0;
		int evTotal = 0;
		for (int i = 0; i < 6 && cy + 8 <= bottom; i++) {
			int iv = d.ivs()[i];
			int ev = d.evs()[i];
			ivTotal += Math.max(iv, 0);
			evTotal += Math.max(ev, 0);
			drawScaled(g, font, Details.STAT_LABELS[i], left, cy, 0.8F, Theme.TEXT);
			drawStatValue(g, font, iv, 31, ivX, cy, d.ivsBase()[i] >= 0 && iv != d.ivsBase()[i]);
			drawStatValue(g, font, ev, 252, evX, cy, false);
			cy += 9;
		}
		if (cy + 8 <= bottom) {
			cy = line(g, font, "Total  IV " + ivTotal + "/186   EV " + evTotal + "/510", left, cy, Theme.MUTED);
		}
		cy += 3;

		// Attaques.
		if (cy + 8 <= bottom) {
			cy = line(g, font, "Attaques", left, cy, Theme.MUTED);
		}
		for (String move : d.moves()) {
			if (cy + 8 > bottom) {
				break;
			}
			cy = line(g, font, "- " + move, left, cy, Theme.TEXT);
		}
	}

	/** Une ligne de texte réduit ; renvoie la position de la ligne suivante. */
	private static int line(GuiGraphics g, Font font, String text, int x, int y, int color) {
		drawScaled(g, font, text, x, y, 0.8F, color);
		return y + 9;
	}

	/** Valeur + petite barre (couleur selon le remplissage : doré quand c'est le maximum). */
	private static void drawStatValue(GuiGraphics g, Font font, int value, int max, int x, int y, boolean boosted) {
		if (value < 0) {
			drawScaled(g, font, "?", x, y, 0.8F, Theme.MUTED);
			return;
		}
		drawScaled(g, font, String.valueOf(value), x, y, 0.8F, boosted ? Theme.ACCENT : Theme.TEXT);
		int barX = x + 18;
		int barW = 32;
		float ratio = Math.min(1.0F, (float) value / max);
		int color = ratio >= 1.0F ? GOLD : ratio >= 0.75F ? 0xFF66BB6A : ratio >= 0.4F ? Theme.ACCENT : Theme.MUTED;
		g.fill(barX, y + 1, barX + barW, y + 6, 0xFF14203A);
		if (value > 0) {
			g.fill(barX, y + 1, barX + Math.max(1, (int) (barW * ratio)), y + 6, color);
		}
	}

	// ------------------------------------------------------------------ dessin

	/** Comme drawScaled, avec une ombre : reste lisible par-dessus un modèle 3D. */
	private static void drawScaledShadow(GuiGraphics g, Font font, String text, int x, int y, float scale, int color) {
		g.pose().pushPose();
		g.pose().translate((float) x, (float) y, 0.0F);
		g.pose().scale(scale, scale, 1.0F);
		g.drawString(font, text, 0, 0, color, true);
		g.pose().popPose();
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
		lines.add("Glisser-déposer, ou clic puis clic, pour déplacer");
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

	// ------------------------------------------------------------------ souris

	/** @return true si le clic est consommé (et ne doit donc pas atteindre le PC d'origine). */
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		if (button == 0) {
			UiButton toggle = customUiEnabled ? toOriginal : toCustom;
			if (toggle.contains(mouseX, mouseY)) {
				toggle.click();
				return true;
			}
			if (customUiEnabled) {
				searchFocused = inside(mouseX, mouseY, searchX, searchY, searchW, 18);
				if (searchFocused) {
					return true;
				}
				UiButton[] filterButtons = PcFilter.isActive()
						? new UiButton[]{shinyButton, categoryButton, ballButton, clearButton, nextResult}
						: new UiButton[]{shinyButton, categoryButton, ballButton};
				for (UiButton b : filterButtons) {
					if (b.contains(mouseX, mouseY)) {
						b.click();
						return true;
					}
				}
				if (prevBox.contains(mouseX, mouseY)) {
					prevBox.click();
					return true;
				}
				if (nextBox.contains(mouseX, mouseY)) {
					nextBox.click();
					return true;
				}
				if (diagButton.contains(mouseX, mouseY)) {
					diagButton.click();
					return true;
				}
				if (modelButton.contains(mouseX, mouseY)) {
					modelButton.click();
					return true;
				}
				startPress(mouseX, mouseY);
			}
		} else if (button == 1 && customUiEnabled) {
			// Clic droit : annule un glissement ou un Pokémon « en main ».
			if (carried != null || dragSource != null) {
				setStatus("Déplacement annulé.");
			}
			carried = null;
			dragSource = null;
			dragging = false;
			leftDown = false;
		}
		return customUiEnabled;
	}

	/** Le Pokémon (équipe ou PC) sous la souris, ou null si la case est vide ou hors des cases. */
	private DragSource sourceAt(double mouseX, double mouseY) {
		int p = partyIndexAt(mouseX, mouseY);
		if (p >= 0) {
			PokemonInfo info = partyAt(p);
			return info == null ? null : new DragSource(true, p, -1, info);
		}
		int c = pcIndexAt(mouseX, mouseY);
		PokemonInfo info = c >= 0 ? pcAt(currentBox, c) : null;
		return info == null ? null : new DragSource(false, c, currentBox, info);
	}

	/** Bouton enfoncé : ce sera soit un clic (prendre / déposer), soit un glissement. */
	private void startPress(double mouseX, double mouseY) {
		leftDown = true;
		dragging = false;
		dragSource = sourceAt(mouseX, mouseY);
		pressX = (int) mouseX;
		pressY = (int) mouseY;
	}

	private boolean overCell(double mouseX, double mouseY) {
		return partyIndexAt(mouseX, mouseY) >= 0 || pcIndexAt(mouseX, mouseY) >= 0;
	}

	/** @return true si le relâchement est consommé. */
	public boolean mouseReleased(double mouseX, double mouseY, int button) {
		if (!customUiEnabled) {
			return false;
		}
		if (button == 0) {
			DragSource pressed = dragSource;
			boolean wasDragging = dragging;
			leftDown = false;
			dragSource = null;
			dragging = false;
			if (wasDragging && pressed != null) {
				// Glisser-déposer : on lâche sur une case.
				carried = null;
				drop(pressed, mouseX, mouseY);
			} else if (carried != null) {
				// Deuxième clic du mode « clic puis clic ».
				DragSource from = carried;
				carried = null;
				if (overCell(mouseX, mouseY) && !from.sameCell(pressed)) {
					drop(from, mouseX, mouseY);
				} else {
					setStatus("Déplacement annulé.");
				}
			} else if (pressed != null) {
				// Premier clic : le Pokémon est pris « en main » (et sélectionné pour le panneau de détails).
				carried = pressed;
				selectedUuid = pressed.info().uuid();
			} else {
				selectedUuid = null;
			}
		}
		return true;
	}

	/** Pokémon lâché sur une case : déplacement ou échange, selon l'origine et la destination. */
	private void drop(DragSource src, double mouseX, double mouseY) {
		int toParty = partyIndexAt(mouseX, mouseY);
		int toPc = toParty >= 0 ? -1 : pcIndexAt(mouseX, mouseY);
		if (toParty < 0 && toPc < 0) {
			return; // lâché en dehors des cases : on annule
		}
		if (src.info().uuid() == null) {
			setError("Ce Pokémon n'a pas pu être lu.");
			return;
		}
		boolean sameSpot = toParty >= 0
				? src.inParty() && src.index() == toParty
				: !src.inParty() && src.box() == currentBox && src.index() == toPc;
		if (sameSpot) {
			return;
		}
		if (boxes == null) {
			setError("Le PC n'est pas encore chargé.");
			return;
		}
		if ((src.inParty() || toParty >= 0) && party == null) {
			setError("Équipe illisible : impossible de déplacer depuis ou vers l'équipe (bouton « Copier diagnostic »).");
			return;
		}
		PokemonInfo target = toParty >= 0 ? partyAt(toParty) : pcAt(currentBox, toPc);
		if (target != null && target.uuid() == null) {
			setError("Le Pokémon de la case visée n'a pas pu être lu.");
			return;
		}
		if (!canSend()) {
			return;
		}

		UUID id = src.info().uuid();
		String error;
		if (!src.inParty() && toPc >= 0) {
			error = target == null
					? CobblemonBridge.movePcToPc(id, src.box(), src.index(), currentBox, toPc)
					: CobblemonBridge.swapPcPc(id, src.box(), src.index(), target.uuid(), currentBox, toPc);
		} else if (!src.inParty()) {
			error = target == null
					? CobblemonBridge.moveToParty(id, src.box(), src.index(), toParty)
					: CobblemonBridge.swapPartyAndPc(target.uuid(), toParty, id, src.box(), src.index());
		} else if (toPc >= 0) {
			error = target == null
					? CobblemonBridge.moveToPc(id, src.index(), currentBox, toPc)
					: CobblemonBridge.swapPartyAndPc(id, src.index(), target.uuid(), currentBox, toPc);
		} else {
			error = CobblemonBridge.movePartyToParty(id, src.index(), toParty);
		}
		if (error != null) {
			setError(error);
		} else {
			setStatus("Ordre envoyé : " + src.info().displayName());
		}
		lastRefresh = frame - 1000; // relire le PC dès l'image suivante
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

	/** @return true si la molette est consommée (changement de boîte, même pendant un glissement). */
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

	/** @return true si la touche est consommée (quand le champ de recherche a le focus). */
	public boolean keyPressed(int key, int scancode, int modifiers) {
		if (!customUiEnabled || !searchFocused) {
			return false;
		}
		if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
			searchFocused = false;
		} else if (key == GLFW.GLFW_KEY_BACKSPACE) {
			PcFilter.backspace();
		} else if (key == GLFW.GLFW_KEY_DELETE) {
			PcFilter.setText("");
		} else if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
			if (key == GLFW.GLFW_KEY_V) {
				String clipboard = Minecraft.getInstance().keyboardHandler.getClipboard();
				if (clipboard != null) {
					PcFilter.append(clipboard.replaceAll("[\\r\\n]+", " "));
				}
			}
		} else {
			String typed = typedCharacter(key, scancode);
			if (typed != null) {
				PcFilter.append(typed);
			}
		}
		return true;
	}

	/**
	 * Caractère correspondant à une touche, selon le clavier (AZERTY compris). Les touches de chiffres donnent
	 * toujours un chiffre, même sans Maj. Les accents ne comptent pas dans la recherche.
	 */
	private static String typedCharacter(int key, int scancode) {
		if (key >= GLFW.GLFW_KEY_0 && key <= GLFW.GLFW_KEY_9) {
			return String.valueOf((char) ('0' + (key - GLFW.GLFW_KEY_0)));
		}
		if (key >= GLFW.GLFW_KEY_KP_0 && key <= GLFW.GLFW_KEY_KP_9) {
			return String.valueOf((char) ('0' + (key - GLFW.GLFW_KEY_KP_0)));
		}
		if (key == GLFW.GLFW_KEY_SPACE) {
			return " ";
		}
		String name = GLFW.glfwGetKeyName(key, scancode);
		return name == null || name.isEmpty() ? null : name.toLowerCase(Locale.ROOT);
	}
}
