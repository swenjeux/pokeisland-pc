package fr.pokeisland.pcui.client;

import fr.pokeisland.pcui.PokeIslandPcUi;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Lit (et modifie) le PC et l'équipe côté client dans Cobblemon.
 *
 * On passe par la réflexion (appel des méthodes par leur nom) pour que le mod compile sans dépendre
 * du code de Cobblemon, et qu'en cas de différence de version on obtienne un message clair dans les
 * logs au lieu d'un plantage.
 */
final class CobblemonBridge {
	/** Dernier message d'erreur de lecture (null si la lecture a fonctionné). */
	static String lastError;

	private static final String PKG_PACKETS = "com.cobblemon.mod.common.net.messages.server.storage.";
	private static final String CLS_PC_POSITION = "com.cobblemon.mod.common.api.storage.pc.PCPosition";
	private static final String CLS_PARTY_POSITION = "com.cobblemon.mod.common.api.storage.party.PartyPosition";

	/** Aspects qui marquent un Pokémon événement (à compléter avec les autres événements). */
	private static final Set<String> EVENT_ASPECTS = Set.of("eclipse", "halloween");

	private static boolean failureLogged;

	private CobblemonBridge() {
	}

	// ---------------------------------------------------------------- lecture

	private static Object clientStorage() throws Exception {
		Class<?> clientClass = Class.forName("com.cobblemon.mod.common.client.CobblemonClient");
		Object instance = clientClass.getField("INSTANCE").get(null);
		return call(instance, "getStorage");
	}

	/** @return les boîtes (chaque boîte = liste de cases, null = case vide), ou null si illisible. */
	static List<List<PokemonInfo>> readBoxes() {
		try {
			Object pcStores = call(clientStorage(), "getPcStores");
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
				result.add(readSlots(call(box, "getSlots")));
			}
			lastError = null;
			failureLogged = false;
			return result;
		} catch (Throwable t) {
			fail("Lecture du PC impossible", t);
			lastError = "Lecture du PC impossible (voir logs/latest.log).";
			return null;
		}
	}

	/** @return les cases de l'équipe (null = case vide), ou null si illisible. */
	static List<PokemonInfo> readParty() {
		try {
			Object party = call(clientStorage(), "getMyParty");
			return readSlots(call(party, "getSlots"));
		} catch (Throwable t) {
			fail("Lecture de l'équipe impossible", t);
			return null;
		}
	}

	private static List<PokemonInfo> readSlots(Object slotsObj) throws Exception {
		List<PokemonInfo> slots = new ArrayList<>();
		if (slotsObj instanceof List<?> slotList) {
			for (Object pokemon : slotList) {
				slots.add(pokemon == null ? null : readPokemon(pokemon));
			}
		}
		return slots;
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
		Object aspectsObj = callOrNull(pokemon, "getAspects");
		String speciesId = String.valueOf(callOrNull(species, "getResourceIdentifier"));
		Object form = callOrNull(pokemon, "getForm");
		String formName = form == null ? "" : String.valueOf(callOrNull(form, "getName"));

		Category category = detectCategory(labelsObj, aspectsObj);
		String debug = speciesId + " | forme=" + formName + " | etiquettes=" + labelsObj
				+ " | aspects=" + aspectsObj
				+ " | donnees=" + shortData(callOrNull(pokemon, "getPersistentData"))
				+ " | pokeball=" + ballId;
		Object uuid = callOrNull(pokemon, "getUuid");
		return new PokemonInfo(name, dex, shiny, level, nickname, ball, ballId, category, debug,
				uuid instanceof UUID u ? u : null, pokemon);
	}

	private static Set<String> lowerSet(Object collection) {
		Set<String> set = new HashSet<>();
		if (collection instanceof Collection<?> c) {
			for (Object o : c) {
				set.add(String.valueOf(o).toLowerCase(Locale.ROOT));
			}
		}
		return set;
	}

	/** Catégorie, dans l'ordre : Fusion, Événement, Légendaire, Fabuleux, Ultra-chimère, Paradoxe. */
	private static Category detectCategory(Object labelsObj, Object aspectsObj) {
		Set<String> labels = lowerSet(labelsObj);
		Set<String> aspects = lowerSet(aspectsObj);
		if (labels.contains("custom")) {
			return Category.FUSION;
		}
		for (String eventAspect : EVENT_ASPECTS) {
			if (aspects.contains(eventAspect)) {
				return Category.EVENT;
			}
		}
		if (labels.contains("legendary")) {
			return Category.LEGENDARY;
		}
		if (labels.contains("mythical")) {
			return Category.MYTHICAL;
		}
		if (labels.contains("ultra_beast")) {
			return Category.ULTRA_BEAST;
		}
		if (labels.contains("paradox")) {
			return Category.PARADOX;
		}
		return Category.NONE;
	}

	/** Données perso du Pokémon, sans les coordonnées du pâturage (inutiles ici). */
	private static String shortData(Object data) {
		String s = String.valueOf(data).replaceAll("pokeisland_pasture_[a-z]+:[^,}]*,?", "");
		if (s.equals("{}") || s.equals("{,}")) {
			return "{}";
		}
		return s.length() > 200 ? s.substring(0, 200) + "..." : s;
	}

	// ------------------------------------------------------------ déplacements

	private interface PacketAction {
		Object build() throws Exception;
	}

	/** Construit puis envoie un paquet. @return null si l'ordre est parti, sinon un message d'erreur à afficher. */
	private static String sendAction(String what, PacketAction action) {
		try {
			send(action.build());
			return null;
		} catch (Throwable t) {
			fail("Déplacement " + what + " impossible", t);
			return "Déplacement impossible (voir logs/latest.log).";
		}
	}

	/** PC -> équipe (place libre). */
	static String moveToParty(UUID pokemon, int box, int pcSlot, int partySlot) {
		return sendAction("PC -> équipe", () -> buildPacket("MovePCPokemonToPartyPacket", pokemon,
				newPosition(CLS_PC_POSITION, box, pcSlot), newPosition(CLS_PARTY_POSITION, partySlot)));
	}

	/** Équipe -> PC (place libre). */
	static String moveToPc(UUID pokemon, int partySlot, int box, int pcSlot) {
		return sendAction("équipe -> PC", () -> buildPacket("MovePartyPokemonToPCPacket", pokemon,
				newPosition(CLS_PARTY_POSITION, partySlot), newPosition(CLS_PC_POSITION, box, pcSlot)));
	}

	/** PC -> PC (autre case, éventuellement autre boîte). */
	static String movePcToPc(UUID pokemon, int fromBox, int fromSlot, int toBox, int toSlot) {
		return sendAction("PC -> PC", () -> buildPacket("MovePCPokemonPacket", pokemon,
				newPosition(CLS_PC_POSITION, fromBox, fromSlot), newPosition(CLS_PC_POSITION, toBox, toSlot)));
	}

	/** Équipe -> équipe (changement d'ordre). */
	static String movePartyToParty(UUID pokemon, int fromSlot, int toSlot) {
		return sendAction("équipe -> équipe", () -> buildPacket("MovePartyPokemonPacket", pokemon,
				newPosition(CLS_PARTY_POSITION, fromSlot), newPosition(CLS_PARTY_POSITION, toSlot)));
	}

	/** Échange un Pokémon de l'équipe avec un Pokémon du PC. */
	static String swapPartyAndPc(UUID partyPokemon, int partySlot, UUID pcPokemon, int box, int pcSlot) {
		return sendAction("échange équipe <-> PC", () -> buildSwapPacket(
				partyPokemon, newPosition(CLS_PARTY_POSITION, partySlot),
				pcPokemon, newPosition(CLS_PC_POSITION, box, pcSlot)));
	}

	/**
	 * Le paquet d'échange a deux identifiants : on regarde le NOM des champs de la classe (partyPokemonID,
	 * pcPokemonID...) pour savoir lequel va où, car leur ordre n'est pas garanti.
	 */
	private static Object buildSwapPacket(UUID partyId, Object partyPos, UUID pcId, Object pcPos) throws Exception {
		Class<?> cls = findPacketClass("SwapPCPartyPokemonPacket");
		List<Field> fields = new ArrayList<>();
		for (Field f : cls.getDeclaredFields()) {
			if (!Modifier.isStatic(f.getModifiers())) {
				fields.add(f);
			}
		}
		for (Constructor<?> k : cls.getConstructors()) {
			Class<?>[] types = k.getParameterTypes();
			if (types.length != fields.size()) {
				continue;
			}
			Object[] args = new Object[types.length];
			boolean ok = true;
			int uuidCount = 0;
			for (int i = 0; i < types.length && ok; i++) {
				String n = fields.get(i).getName().toLowerCase(Locale.ROOT);
				if (types[i] == UUID.class) {
					args[i] = n.contains("party") ? partyId : n.contains("pc") ? pcId : (uuidCount == 0 ? partyId : pcId);
					uuidCount++;
				} else if (types[i].isInstance(partyPos)) {
					args[i] = partyPos;
				} else if (types[i].isInstance(pcPos)) {
					args[i] = pcPos;
				} else {
					ok = false;
				}
			}
			if (ok) {
				return k.newInstance(args);
			}
		}
		throw new NoSuchMethodException("Aucun constructeur compatible dans " + cls.getName()
				+ " ; champs : " + fields + " ; constructeurs : " + Arrays.toString(cls.getConstructors()));
	}

	private static Class<?> findPacketClass(String simpleName) throws ClassNotFoundException {
		StringBuilder tried = new StringBuilder();
		for (String pkg : new String[]{PKG_PACKETS + "pc.", PKG_PACKETS, PKG_PACKETS + "party."}) {
			try {
				return Class.forName(pkg + simpleName);
			} catch (ClassNotFoundException e) {
				tried.append(pkg).append(simpleName).append(" (absent) ");
			}
		}
		throw new ClassNotFoundException("Paquet introuvable : " + tried);
	}

	/** Construit une position (PCPosition ou PartyPosition) à partir de nombres entiers. */
	private static Object newPosition(String className, int... values) throws Exception {
		Class<?> cls = Class.forName(className);
		for (Constructor<?> k : cls.getConstructors()) {
			Class<?>[] types = k.getParameterTypes();
			if (types.length != values.length) {
				continue;
			}
			boolean allInts = true;
			Object[] args = new Object[values.length];
			for (int i = 0; i < types.length; i++) {
				allInts &= types[i] == int.class;
				args[i] = values[i];
			}
			if (allInts) {
				return k.newInstance(args);
			}
		}
		throw new NoSuchMethodException("Aucun constructeur à " + values.length + " entier(s) dans " + className
				+ " : " + Arrays.toString(cls.getConstructors()));
	}

	/**
	 * Construit un paquet Cobblemon en associant chaque paramètre du constructeur à l'objet du bon type
	 * (l'ordre des paramètres n'a donc pas d'importance).
	 */
	private static Object buildPacket(String simpleName, Object... pool) throws Exception {
		Class<?> cls = findPacketClass(simpleName);
		for (Constructor<?> k : cls.getConstructors()) {
			Class<?>[] types = k.getParameterTypes();
			if (types.length != pool.length) {
				continue;
			}
			boolean[] used = new boolean[pool.length];
			Object[] args = new Object[types.length];
			boolean ok = true;
			for (int i = 0; i < types.length && ok; i++) {
				ok = false;
				for (int j = 0; j < pool.length; j++) {
					if (!used[j] && wrap(types[i]).isInstance(pool[j])) {
						used[j] = true;
						args[i] = pool[j];
						ok = true;
						break;
					}
				}
			}
			if (ok) {
				return k.newInstance(args);
			}
		}
		throw new NoSuchMethodException("Aucun constructeur compatible dans " + cls.getName()
				+ " ; constructeurs : " + Arrays.toString(cls.getConstructors()));
	}

	private static Class<?> wrap(Class<?> c) {
		if (!c.isPrimitive()) {
			return c;
		}
		if (c == int.class) {
			return Integer.class;
		}
		if (c == boolean.class) {
			return Boolean.class;
		}
		return Object.class;
	}

	/** Envoie un paquet au serveur. */
	private static void send(Object packet) throws Exception {
		try {
			call(packet, "sendToServer");
			return;
		} catch (NoSuchMethodException ignored) {
			// pas de méthode sendToServer() sur le paquet : on essaie CobblemonNetwork
		}
		Class<?> net = Class.forName("com.cobblemon.mod.common.CobblemonNetwork");
		Object instance = net.getField("INSTANCE").get(null);
		for (Method m : net.getMethods()) {
			if (m.getName().equals("sendToServer") && m.getParameterCount() == 1) {
				m.invoke(instance, packet);
				return;
			}
		}
		throw new NoSuchMethodException("Impossible d'envoyer le paquet " + packet.getClass().getName());
	}

	// ----------------------------------------------------------------- détails

	private static final String[] STAT_NAMES = {"HP", "ATTACK", "DEFENCE", "SPECIAL_ATTACK", "SPECIAL_DEFENCE", "SPEED"};

	/** Lit les détails (types, nature, talent, objet, IV, EV, attaques). Ne plante jamais. */
	static Details readDetails(Object pokemon) {
		int[] ivs = new int[6];
		int[] evs = new int[6];
		Arrays.fill(ivs, -1);
		Arrays.fill(evs, -1);
		try {
			Object ivObj = callOrNull(pokemon, "getIvs");
			Object evObj = callOrNull(pokemon, "getEvs");
			Class<?> statsClass = Class.forName("com.cobblemon.mod.common.api.pokemon.stats.Stats");
			for (int i = 0; i < 6; i++) {
				Object stat = null;
				for (Object constant : statsClass.getEnumConstants()) {
					if (((Enum<?>) constant).name().equals(STAT_NAMES[i])) {
						stat = constant;
					}
				}
				if (stat != null) {
					ivs[i] = statValue(ivObj, stat);
					evs[i] = statValue(evObj, stat);
				}
			}
		} catch (Throwable ignored) {
			// valeurs restent à -1 (affichées « ? »)
		}

		Object species = callOrNull(pokemon, "getSpecies");
		String types = typeName(callOrNull(species, "getPrimaryType"));
		String second = typeName(callOrNull(species, "getSecondaryType"));
		if (second != null) {
			types = (types == null ? "?" : types) + " / " + second;
		}

		String gender = switch (String.valueOf(callOrNull(pokemon, "getGender")).toUpperCase(Locale.ROOT)) {
			case "MALE" -> "Mâle";
			case "FEMALE" -> "Femelle";
			case "GENDERLESS" -> "Sans genre";
			default -> "?";
		};

		String heldItem = "Aucun";
		Object stack = callOrNull(pokemon, "heldItem");
		if (stack instanceof ItemStack item && !item.isEmpty()) {
			heldItem = item.getHoverName().getString();
		}

		List<String> moves = new ArrayList<>();
		Object moveSet = callOrNull(pokemon, "getMoveSet");
		Object moveList = moveSet == null ? null : callOrNull(moveSet, "getMoves");
		if (moveList instanceof List<?> list) {
			for (Object move : list) {
				if (move != null) {
					moves.add(translatedName(move));
				}
			}
		}

		return new Details(types == null ? "?" : types, gender,
				translatedName(callOrNull(pokemon, "getNature")),
				translatedName(callOrNull(pokemon, "getAbility")),
				heldItem, ivs, evs, moves);
	}

	/** Valeur d'une statistique (IV ou EV), ou -1 si illisible. */
	private static int statValue(Object stats, Object stat) {
		if (stats == null) {
			return -1;
		}
		for (String name : new String[]{"getOrDefault", "get"}) {
			for (Method m : stats.getClass().getMethods()) {
				if (m.getName().equals(name) && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(stat)) {
					try {
						Object value = m.invoke(stats, stat);
						if (value instanceof Number n) {
							return n.intValue();
						}
					} catch (Throwable ignored) {
						// on essaie la méthode suivante
					}
				}
			}
		}
		return -1;
	}

	private static String typeName(Object type) {
		if (type == null) {
			return null;
		}
		return translatedName(type);
	}

	/** Nom affichable d'une nature, d'un talent, d'une attaque ou d'un type (traduit si possible). */
	private static String translatedName(Object obj) {
		if (obj == null) {
			return "?";
		}
		Object display = callOrNull(obj, "getDisplayName");
		if (display instanceof Component c) {
			return c.getString();
		}
		if (display instanceof String key && I18n.exists(key)) {
			return I18n.get(key);
		}
		return prettify(String.valueOf(callOrNull(obj, "getName")));
	}

	/** « cobblemon:poke_ball » ou « thunder_wave » -> « Poke Ball » / « Thunder Wave ». */
	private static String prettify(String id) {
		String path = id.substring(id.indexOf(':') + 1);
		StringBuilder sb = new StringBuilder();
		for (String word : path.replace('_', ' ').split(" ")) {
			if (!word.isEmpty()) {
				sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1)).append(' ');
			}
		}
		return sb.toString().trim();
	}

	// ------------------------------------------------------------------ outils

	private static void fail(String what, Throwable t) {
		Throwable cause = t instanceof InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : t;
		// Les erreurs de lecture (répétées à chaque rafraîchissement) ne sont écrites qu'une fois ; celles des déplacements, toujours.
		if (!failureLogged || what.startsWith("Déplacement")) {
			failureLogged = true;
			PokeIslandPcUi.LOGGER.error("[PokéIsland PC UI] {} : {}", what, cause.toString(), cause);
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
