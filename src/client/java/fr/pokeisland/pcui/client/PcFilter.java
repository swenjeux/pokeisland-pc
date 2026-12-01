package fr.pokeisland.pcui.client;

import java.text.Normalizer;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Recherche et filtres du PC. L'état est conservé pendant toute la session (même si tu fermes et rouvres le PC).
 *
 * Texte de recherche : plusieurs mots possibles, tous doivent correspondre (nom, surnom, type, Pokéball, catégorie,
 * « shiny », numéro de Pokédex). Pour le niveau : min50 (50 ou plus), max20 (20 ou moins), niv35 (exactement 35).
 * Les accents et les majuscules sont ignorés.
 */
final class PcFilter {
	/** Catégories proposées par le bouton « Catégorie » (après « toutes » et « spéciales »). */
	private static final Category[] SPECIALS = {Category.FUSION, Category.EVENT_ECLIPSE, Category.EVENT_HALLOWEEN,
			Category.LEGENDARY, Category.MYTHICAL, Category.ULTRA_BEAST, Category.PARADOX};

	private static String text = "";
	private static boolean shinyOnly;
	/** 0 = toutes, 1 = toutes les spéciales, 2.. = une catégorie précise. */
	private static int category;
	private static String ball;
	private static int version;

	private PcFilter() {
	}

	/** Change à chaque modification : sert à savoir quand recompter les résultats. */
	static int version() {
		return version;
	}

	static boolean isActive() {
		return !text.isBlank() || shinyOnly || category != 0 || ball != null;
	}

	static String text() {
		return text;
	}

	static void setText(String value) {
		text = value.length() > 60 ? value.substring(0, 60) : value;
		version++;
	}

	static void append(String chars) {
		setText(text + chars);
	}

	static void backspace() {
		if (!text.isEmpty()) {
			setText(text.substring(0, text.length() - 1));
		}
	}

	static boolean shinyOnly() {
		return shinyOnly;
	}

	static void toggleShiny() {
		shinyOnly = !shinyOnly;
		version++;
	}

	static void cycleCategory() {
		category = (category + 1) % (SPECIALS.length + 2);
		version++;
	}

	static String categoryLabel() {
		if (category == 0) {
			return "toutes";
		}
		return category == 1 ? "spéciales" : SPECIALS[category - 2].label.toLowerCase(Locale.ROOT);
	}

	static boolean categoryActive() {
		return category != 0;
	}

	/** Passe à la Pokéball suivante parmi celles présentes dans le PC, puis revient à « toutes ». */
	static void cycleBall(Collection<String> available) {
		List<String> balls = List.copyOf(new TreeSet<>(available));
		if (balls.isEmpty()) {
			ball = null;
		} else if (ball == null) {
			ball = balls.get(0);
		} else {
			int next = balls.indexOf(ball) + 1;
			ball = next <= 0 || next >= balls.size() ? null : balls.get(next);
		}
		version++;
	}

	static String ballLabel() {
		return ball == null ? "toutes" : ball;
	}

	static boolean ballActive() {
		return ball != null;
	}

	static void clear() {
		text = "";
		shinyOnly = false;
		category = 0;
		ball = null;
		version++;
	}

	private static String normalize(String s) {
		return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
	}

	private static Integer number(String digits) {
		if (digits.isEmpty() || digits.length() > 4) {
			return null;
		}
		for (int i = 0; i < digits.length(); i++) {
			if (!Character.isDigit(digits.charAt(i))) {
				return null;
			}
		}
		return Integer.parseInt(digits);
	}

	/** Ce Pokémon correspond-il à la recherche et aux filtres actifs ? */
	static boolean matches(PokemonInfo p) {
		if (shinyOnly && !p.shiny()) {
			return false;
		}
		if (category == 1 && p.category() == Category.NONE) {
			return false;
		}
		if (category >= 2 && p.category() != SPECIALS[category - 2]) {
			return false;
		}
		if (ball != null && !ball.equals(p.ball())) {
			return false;
		}
		if (text.isBlank()) {
			return true;
		}
		String haystack = normalize(p.displayName() + " " + p.species() + " " + p.englishName() + " " + (p.types() == null ? "" : p.types())
				+ " " + (p.ball() == null ? "" : p.ball()) + " " + p.category().label
				+ (p.shiny() ? " shiny" : "") + " " + p.dexLabel());
		for (String token : normalize(text).trim().split("\\s+")) {
			if (token.isEmpty()) {
				continue;
			}
			Integer level;
			if (token.startsWith("min") && (level = number(token.substring(3))) != null) {
				if (p.level() < level) {
					return false;
				}
			} else if (token.startsWith("max") && (level = number(token.substring(3))) != null) {
				if (p.level() > level) {
					return false;
				}
			} else if (token.startsWith("niv") && (level = number(token.substring(3))) != null) {
				if (p.level() != level) {
					return false;
				}
			} else if (number(token.startsWith("#") ? token.substring(1) : token) != null) {
				if (p.dex() != number(token.startsWith("#") ? token.substring(1) : token)) {
					return false;
				}
			} else if (!haystack.contains(token)) {
				return false;
			}
		}
		return true;
	}
}
