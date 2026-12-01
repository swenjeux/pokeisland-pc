package fr.pokeisland.pcui.client;

import net.minecraft.client.gui.GuiGraphics;

/** Palette de couleurs (ARGB) partagée par tous les éléments de la nouvelle interface. */
final class Theme {
	static final int BACKGROUND = 0xF00E1626;
	static final int HEADER = 0xFF16223A;
	static final int SLOT = 0xFF22345A;
	static final int SLOT_BORDER = 0xFF2F4A7D;
	static final int ACCENT = 0xFF4FC3F7;
	static final int BUTTON = 0xFF24406B;
	static final int BUTTON_HOVER = 0xFF2F5A99;
	static final int BUTTON_ACTIVE = 0xFF1565C0;
	static final int BORDER = 0xFF3C5F9E;
	static final int TEXT = 0xFFFFFFFF;
	static final int MUTED = 0xFF9FB3D1;

	private Theme() {
	}

	/** Contour de 1 pixel dessiné avec quatre rectangles. */
	static void outline(GuiGraphics g, int x, int y, int w, int h, int color) {
		g.fill(x, y, x + w, y + 1, color);
		g.fill(x, y + h - 1, x + w, y + h, color);
		g.fill(x, y + 1, x + 1, y + h - 1, color);
		g.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
	}
}
