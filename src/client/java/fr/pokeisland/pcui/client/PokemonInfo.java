package fr.pokeisland.pcui.client;

/** Ce que l'interface sait afficher d'un Pokémon du PC (copie en lecture seule). */
record PokemonInfo(String species, int dex, boolean shiny, int level, String nickname,
				   String ball, String ballId, Category category, String debug) {

	/** Surnom s'il y en a un, sinon nom de l'espèce. */
	String displayName() {
		return nickname != null && !nickname.isBlank() ? nickname : species;
	}

	/** Numéro de Pokédex au format #025, ou #??? si inconnu. */
	String dexLabel() {
		return dex > 0 ? String.format("#%03d", dex) : "#???";
	}
}
