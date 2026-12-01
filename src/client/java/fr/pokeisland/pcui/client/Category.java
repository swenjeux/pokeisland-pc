package fr.pokeisland.pcui.client;

/**
 * Catégorie spéciale d'un Pokémon, dans l'ordre de priorité demandé :
 * Fusion, Événement, Légendaire, Fabuleux, Ultra-chimère, Paradoxe.
 * Chaque événement a son propre nom et sa propre couleur.
 */
enum Category {
	NONE("", 0),
	FUSION("Fusion", 0xFFE53935),
	EVENT_ECLIPSE("Éclipse", 0xFF7986CB),
	EVENT_HALLOWEEN("Halloween", 0xFFFFB74D),
	LEGENDARY("Légendaire", 0xFFAB47BC),
	MYTHICAL("Fabuleux", 0xFFF06292),
	ULTRA_BEAST("Ultra-chimère", 0xFF66BB6A),
	PARADOX("Paradoxe", 0xFFEF6C00);

	final String label;
	final int color;

	Category(String label, int color) {
		this.label = label;
		this.color = color;
	}

	boolean isEvent() {
		return this == EVENT_ECLIPSE || this == EVENT_HALLOWEEN;
	}
}
