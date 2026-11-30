package fr.pokeisland.pcui.client;

import fr.pokeisland.pcui.PokeIslandPcUi;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Lit le contenu du PC côté client dans Cobblemon.
 *
 * On passe par la réflexion (appel des méthodes par leur nom) pour que le mod compile sans dépendre
 * du code de Cobblemon, et qu'en cas de différence de version on obtienne un message clair dans les
 * logs au lieu d'un plantage. Tout est en LECTURE SEULE : rien n'est envoyé au serveur.
 */
final class CobblemonBridge {
	/** Dernier message d'erreur (null si la lecture a fonctionné). */
	static String lastError;

	private static boolean failureLogged;

	private CobblemonBridge() {
	}

	/** @return les boîtes (chaque boîte = liste de cases, null = case vide), ou null si illisible. */
	static List<List<PokemonInfo>> readBoxes() {
		try {
			Class<?> clientClass = Class.forName("com.cobblemon.mod.common.client.CobblemonClient");
			Object instance = clientClass.getField("INSTANCE").get(null);
			Object storage = call(instance, "getStorage");
			Object pcStores = call(storage, "getPcStores");
			if (!(pcStores instanceof Map<?, ?> map) || map.isEmpty()) {
				lastError = "Le serveur n'a pas encore envoyé ton PC.";
				return null;
			}
			Object pc = map.values().iterator().next();
			Object boxesObj = call(pc, "getBoxes");
			if (!(boxesObj instanceof List<?> boxList)) {
				throw new IllegalStateException("getBoxes() ne renvoie pas une liste");
			}

			List<List<PokemonInfo>> result = new ArrayList<>();
			for (Object box : boxList) {
				List<PokemonInfo> slots = new ArrayList<>();
				Object slotsObj = call(box, "getSlots");
				if (slotsObj instanceof List<?> slotList) {
					for (Object pokemon : slotList) {
						slots.add(pokemon == null ? null : readPokemon(pokemon));
					}
				}
				result.add(slots);
			}
			lastError = null;
			failureLogged = false;
			return result;
		} catch (Throwable t) {
			Throwable cause = t instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null
					? ite.getCause() : t;
			lastError = "Lecture du PC impossible (voir logs/latest.log).";
			if (!failureLogged) {
				failureLogged = true;
				PokeIslandPcUi.LOGGER.error("[PokéIsland PC UI] Lecture du PC impossible : {}", cause.toString(), cause);
			}
			return null;
		}
	}

	private static PokemonInfo readPokemon(Object pokemon) throws Exception {
		Object species = call(pokemon, "getSpecies");
		String name = capitalize(String.valueOf(callOrNull(species, "getName")));
		int dex = toInt(callOrNull(species, "getNationalPokedexNumber"));
		boolean shiny = Boolean.TRUE.equals(callOrNull(pokemon, "getShiny"));
		int level = toInt(callOrNull(pokemon, "getLevel"));

		String nickname = null;
		Object nick = callOrNull(pokemon, "getNickname");
		if (nick instanceof Component component) {
			nickname = component.getString();
		}

		String ball = null;
		String ballId = null;
		Object caughtBall = callOrNull(pokemon, "getCaughtBall");
		if (caughtBall != null) {
			Object ballName = callOrNull(caughtBall, "getName");
			if (ballName != null) {
				ballId = String.valueOf(ballName);
				ball = prettyBallName(ballId);
			}
		}

		Object labelsObj = callOrNull(species, "getLabels");
		Category category = detectCategory(labelsObj);
		logDiagnostic(pokemon, species, labelsObj);
		return new PokemonInfo(name, dex, shiny, level, nickname, ball, ballId, category);
	}

	/** Catégorie d'après les étiquettes Cobblemon (fusions et événements : pas encore gérés). */
	private static Category detectCategory(Object labelsObj) {
		if (!(labelsObj instanceof java.util.Collection<?> labels)) {
			return Category.NONE;
		}
		java.util.Set<String> set = new java.util.HashSet<>();
		for (Object label : labels) {
			set.add(String.valueOf(label).toLowerCase(java.util.Locale.ROOT));
		}
		if (set.contains("legendary")) {
			return Category.LEGENDARY;
		}
		if (set.contains("mythical")) {
			return Category.MYTHICAL;
		}
		if (set.contains("ultra_beast")) {
			return Category.ULTRA_BEAST;
		}
		if (set.contains("paradox")) {
			return Category.PARADOX;
		}
		return Category.NONE;
	}

	private static final java.util.Set<String> DIAG_SEEN = new java.util.HashSet<>();

	/**
	 * Écrit une fois par espèce/forme, dans logs/latest.log, les informations qui permettront de repérer
	 * les fusions et les Pokémon événement (identifiant de l'espèce, étiquettes, aspects, données perso).
	 */
	private static void logDiagnostic(Object pokemon, Object species, Object labels) {
		try {
			Object id = callOrNull(species, "getResourceIdentifier");
			Object form = callOrNull(pokemon, "getForm");
			Object formName = form == null ? null : callOrNull(form, "getName");
			String key = id + "|" + formName + "|" + labels;
			if (DIAG_SEEN.size() >= 400 || !DIAG_SEEN.add(key)) {
				return;
			}
			Object aspects = callOrNull(pokemon, "getAspects");
			String data = String.valueOf(callOrNull(pokemon, "getPersistentData"));
			if (data.length() > 300) {
				data = data.substring(0, 300) + "...";
			}
			PokeIslandPcUi.LOGGER.info("[PokéIsland PC UI] [diag] espece={} forme={} etiquettes={} aspects={} donnees={}",
					id, formName, labels, aspects, data);
		} catch (Throwable ignored) {
			// le diagnostic ne doit jamais gêner l'affichage
		}
	}

	/** « cobblemon:poke_ball » -> « Poké Ball » (nom traduit du jeu si disponible, sinon mise en forme). */
	private static String prettyBallName(String id) {
		String namespace = "cobblemon";
		String path = id;
		int colon = id.indexOf(':');
		if (colon >= 0) {
			namespace = id.substring(0, colon);
			path = id.substring(colon + 1);
		}
		String key = "item." + namespace + "." + path;
		if (I18n.exists(key)) {
			return I18n.get(key);
		}
		StringBuilder sb = new StringBuilder();
		for (String word : path.replace('_', ' ').split(" ")) {
			if (!word.isEmpty()) {
				sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1)).append(' ');
			}
		}
		return sb.toString().trim();
	}

	private static String capitalize(String s) {
		if (s == null || s.isEmpty() || s.equals("null")) {
			return "???";
		}
		return Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}

	private static int toInt(Object o) {
		return o instanceof Number n ? n.intValue() : 0;
	}

	/** Appelle une méthode sans argument par son nom. Lève une erreur détaillée si elle n'existe pas. */
	private static Object call(Object target, String name) throws Exception {
		if (target == null) {
			throw new IllegalStateException("objet vide avant l'appel de " + name + "()");
		}
		Class<?> cls = target.getClass();
		for (Method m : cls.getMethods()) {
			if (m.getName().equals(name) && m.getParameterCount() == 0) {
				try {
					m.setAccessible(true);
				} catch (RuntimeException ignored) {
					// pas grave, la méthode est publique
				}
				return m.invoke(target);
			}
		}
		StringBuilder sb = new StringBuilder();
		for (Method m : cls.getMethods()) {
			if (m.getParameterCount() == 0 && m.getDeclaringClass() != Object.class) {
				sb.append(m.getName()).append(' ');
			}
		}
		throw new NoSuchMethodException(cls.getName() + "#" + name + "() introuvable. Méthodes disponibles : " + sb);
	}

	private static Object callOrNull(Object target, String name) {
		try {
			return call(target, name);
		} catch (Throwable t) {
			return null;
		}
	}
}
