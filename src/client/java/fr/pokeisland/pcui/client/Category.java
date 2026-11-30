package fr.pokeisland.pcui.client;

/**
 * Catégorie spéciale d'un Pokémon, dans l'ordre de priorité demandé :
 * Fusion, Événement, Légendaire, Fabuleux, Ultra-chimère, Paradoxe.
 * (FUSION et EVENT ne sont pas encore détectées : on attend de savoir comment le serveur les repère.)
 */
enum Category {
	NONE("", 0),
	FUSION("Fusion", 0xFFE53935),
	EVENT("Événement", 0xFF26C6DA),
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
}
