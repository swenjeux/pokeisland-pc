package fr.pokeisland.pcui.client;

import java.util.List;

/**
 * Détails d'un Pokémon pour le panneau de droite.
 * ivs et evs : 6 valeurs dans l'ordre PV, Attaque, Défense, Atq. Spé., Déf. Spé., Vitesse (-1 = inconnu).
 */
record Details(String types, String gender, String nature, String ability, String heldItem,
			   int[] ivs, int[] evs, List<String> moves) {

	static final String[] STAT_LABELS = {"PV", "Attaque", "Défense", "Atq. Spé", "Déf. Spé", "Vitesse"};
}
