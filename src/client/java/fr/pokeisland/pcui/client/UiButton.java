package fr.pokeisland.pcui.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

/** Bouton dessiné à la main, au style de la nouvelle interface. */
final class UiButton {
	private final String label;
	private final Runnable action;
	private int x;
	private int y;
	private int w;
	private int h;

	UiButton(String label, Runnable action) {
		this.label = label;
		this.action = action;
	}

	void layout(int x, int y, int w, int h) {
		this.x = x;
		this.y = y;
		this.w = w;
		this.h = h;
	}

	boolean contains(double mouseX, double mouseY) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}

	void render(GuiGraphics g, Font font, int mouseX, int mouseY) {
		boolean hover = contains(mouseX, mouseY);
		g.fill(x, y, x + w, y + h, hover ? Theme.BUTTON_HOVER : Theme.BUTTON);
		Theme.outline(g, x, y, w, h, hover ? Theme.ACCENT : Theme.BORDER);
		int textX = x + (w - font.width(label)) / 2;
		int textY = y + (h - font.lineHeight) / 2 + 1;
		g.drawString(font, label, textX, textY, Theme.TEXT, false);
	}

	void click() {
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
		action.run();
	}
}
