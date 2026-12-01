package fr.pokeisland.pcui.client;

import fr.pokeisland.pcui.PokeIslandPcUi;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Lit (et modifie) le PC et l'équipe côté client dans Cobblemon.
 *
 * On passe par la réflexion (appel des méthodes par leur nom) pour que le mod compile sans dépendre
 * du code de Cobblemon. Quand un nom attendu n'existe pas, le mod cherche tout seul l'élément qui
 * convient (par exemple « la liste qui contient des Pokémon »), et garde une trace des problèmes pour
 * le bouton « Copier diagnostic ».
 */
final class CobblemonBridge {
	/** Dernier message d'erreur de lecture du PC (null si la lecture a fonctionné). */
	static String lastError;
	/** Idem pour l'équipe. */
	static String partyError;
	/** D'où vient la dernière équipe lue (écran ou stockage client). */
	static String partySource = "?";

	private static final String PC_SCREEN_CLASS = "com.cobblemon.mod.common.client.gui.pc.PCGUI";
	private static final String POKEMON_CLASS = "com.cobblemon.mod.common.pokemon.Pokemon";
	private static final String PKG_SERVER_PACKETS = "com.cobblemon.mod.common.net.messages.server.";
	private static final String PKG_PACKETS = PKG_SERVER_PACKETS + "storage.";
	private static final String CLS_PC_POSITION = "com.cobblemon.mod.common.api.storage.pc.PCPosition";
	private static final String CLS_PARTY_POSITION = "com.cobblemon.mod.common.api.storage.party.PartyPosition";

	/** Aspects qui marquent un Pokémon événement, avec la catégorie (nom + couleur) à afficher. */
	private static final Map<String, Category> EVENT_ASPECTS = new LinkedHashMap<>();

	static {
		EVENT_ASPECTS.put("eclipse", Category.EVENT_ECLIPSE);
		EVENT_ASPECTS.put("halloween", Category.EVENT_HALLOWEEN);
	}

	private static boolean failureLogged;
	private static final List<String> RECENT_ERRORS = new ArrayList<>();

	private CobblemonBridge() {
	}

	// ---------------------------------------------------------------- lecture

	private static Object clientStorage() throws Exception {
		Class<?> clientClass = Class.forName("com.cobblemon.mod.common.client.CobblemonClient");
		Object instance = clientClass.getField("INSTANCE").get(null);
		return call(instance, "getStorage");
	}

	/** @return les boîtes (chaque boîte = liste de cases, null = case vide), ou null si illisible. */
	static List<List<PokemonInfo>> readBoxes(Object screen) {
		Throwable firstProblem = null;
		// 1) le PC de l'écran ouvert ; 2) le premier PC du stockage client.
		for (int attempt = 0; attempt < 2; attempt++) {
			try {
				Object pc = attempt == 0 ? prop(screen, "pc") : firstPcStore();
				if (pc == null) {
					continue;
				}
				List<List<PokemonInfo>> result = readBoxesOf(pc);
				lastError = null;
				failureLogged = false;
				return result;
			} catch (Throwable t) {
				if (firstProblem == null) {
					firstProblem = t;
				}
			}
		}
		if (firstProblem != null) {
			fail("Lecture du PC impossible", firstProblem);
			lastError = "Lecture du PC impossible (bouton « Copier diagnostic »).";
		} else {
			lastError = "Le serveur n'a pas encore envoyé ton PC.";
		}
		return null;
	}

	private static Object firstPcStore() throws Exception {
		Object pcStores = call(clientStorage(), "getPcStores");
		if (pcStores instanceof Map<?, ?> map && !map.isEmpty()) {
			return map.values().iterator().next();
		}
		return null;
	}

	private static List<List<PokemonInfo>> readBoxesOf(Object pc) throws Exception {
		Object boxesObj = prop(pc, "boxes");
		if (!(boxesObj instanceof List<?> boxList)) {
			throw new IllegalStateException("liste des boîtes introuvable dans " + pc.getClass().getName());
		}
		List<List<PokemonInfo>> result = new ArrayList<>();
		for (Object box : boxList) {
			List<?> slots = findSlots(box);
			if (slots == null) {
				throw new IllegalStateException("cases introuvables dans " + (box == null ? "null" : box.getClass().getName()));
			}
			result.add(readSlots(slots));
		}
		return result;
	}

	/** @return les cases de l'équipe (null = case vide), ou null si illisible. */
	static List<PokemonInfo> readParty(Object screen) {
		Throwable firstProblem = null;
		// 1) l'équipe de l'écran ouvert ; 2) l'équipe du stockage client.
		for (int attempt = 0; attempt < 2; attempt++) {
			try {
				Object party = attempt == 0 ? prop(screen, "party") : prop(clientStorage(), "myParty");
				if (party == null) {
					continue;
				}
				List<?> slots = findSlots(party);
				if (slots == null) {
					throw new IllegalStateException("cases introuvables dans " + party.getClass().getName());
				}
				List<PokemonInfo> result = readSlots(slots);
				partySource = attempt == 0 ? "écran" : "stockage client";
				partyError = null;
				return result;
			} catch (Throwable t) {
				if (firstProblem == null) {
					firstProblem = t;
				}
			}
		}
		if (firstProblem != null) {
			fail("Lecture de l'équipe impossible", firstProblem);
		}
		partyError = "Équipe illisible";
		return null;
	}

	private static List<PokemonInfo> readSlots(List<?> slotList) {
		List<PokemonInfo> slots = new ArrayList<>();
		for (Object pokemon : slotList) {
			slots.add(pokemon == null ? null : readPokemonSafe(pokemon));
		}
		return slots;
	}

	private static Class<?> pokemonClassCache;

	private static Class<?> pokemonClass() {
		if (pokemonClassCache == null) {
			try {
				pokemonClassCache = Class.forName(POKEMON_CLASS);
			} catch (Throwable ignored) {
				// on se contentera du nom de la classe
			}
		}
		return pokemonClassCache;
	}

	private static boolean isPokemon(Object o) {
		Class<?> cls = pokemonClass();
		return cls != null ? cls.isInstance(o) : o.getClass().getName().endsWith(".Pokemon");
	}

	/** Trouve la liste de cases (Pokémon ou vide) d'une boîte ou de l'équipe, même si son nom change. */
	private static List<?> findSlots(Object store) {
		if (store == null) {
			return null;
		}
		Object direct = prop(store, "slots");
		if (direct instanceof List<?> list && looksLikeSlots(list)) {
			return list;
		}
		for (Method m : store.getClass().getMethods()) {
			if (m.getParameterCount() == 0 && List.class.isAssignableFrom(m.getReturnType())
					&& m.getDeclaringClass() != Object.class) {
				try {
					Object value = m.invoke(store);
					if (value instanceof List<?> list && looksLikeSlots(list)) {
						return list;
					}
				} catch (Throwable ignored) {
					// méthode suivante
				}
			}
		}
		if (store instanceof Iterable<?> iterable) {
			List<Object> list = new ArrayList<>();
			for (Object o : iterable) {
				list.add(o);
			}
			if (looksLikeSlots(list)) {
				return list;
			}
		}
		return null;
	}

	private static boolean looksLikeSlots(List<?> list) {
		if (list.isEmpty()) {
			return false;
		}
		for (Object o : list) {
			if (o != null && !isPokemon(o)) {
				return false;
			}
		}
		return true;
	}

	/** Lit un Pokémon ; en cas de souci sur un seul Pokémon, on affiche une case « Illisible » au lieu de tout casser. */
	private static PokemonInfo readPokemonSafe(Object pokemon) {
		try {
			return readPokemon(pokemon);
		} catch (Throwable t) {
			fail("Lecture d'un Pokémon impossible", t);
			Object uuid = callOrNull(pokemon, "getUuid");
			return new PokemonInfo("Illisible", 0, false, 0, null, null, null, Category.NONE,
					"erreur : " + t, uuid instanceof UUID u ? u : null, pokemon, "", "Illisible");
		}
	}

	private static PokemonInfo readPokemon(Object pokemon) throws Exception {
		Object species = call(pokemon, "getSpecies");
		String englishName = capitalize(String.valueOf(callOrNull(species, "getName")));
		String name = englishName;
		Object translatedName = callOrNull(species, "getTranslatedName");
		if (translatedName instanceof Component component) {
			String t = component.getString();
			if (t != null && !t.isBlank() && !t.startsWith("cobblemon.")) {
				name = t;
			}
		}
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
		String types = typeName(callOrNull(species, "getPrimaryType"));
		String secondType = typeName(callOrNull(species, "getSecondaryType"));
		if (secondType != null) {
			types = (types == null ? "" : types + " ") + secondType;
		}
		return new PokemonInfo(name, dex, shiny, level, nickname, ball, ballId, category, debug,
				uuid instanceof UUID u ? u : null, pokemon, types == null ? "" : types, englishName);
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
		for (Map.Entry<String, Category> event : EVENT_ASPECTS.entrySet()) {
			if (aspects.contains(event.getKey())) {
				return event.getValue();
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
			Throwable cause = t instanceof InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : t;
			String reason = cause instanceof ClassNotFoundException ? "paquet inconnu"
					: cause instanceof NoSuchMethodException ? "paquet incompatible"
					: cause.getClass().getSimpleName();
			return "Déplacement impossible (" + reason + ") - bouton « Copier diagnostic ».";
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

	/** PC -> PC (case libre, éventuellement dans une autre boîte). */
	static String movePcToPc(UUID pokemon, int fromBox, int fromSlot, int toBox, int toSlot) {
		return sendAction("PC -> PC", () -> buildPacket("MovePCPokemonPacket", pokemon,
				newPosition(CLS_PC_POSITION, fromBox, fromSlot), newPosition(CLS_PC_POSITION, toBox, toSlot)));
	}

	/** PC <-> PC : échange deux Pokémon du PC. */
	static String swapPcPc(UUID first, int firstBox, int firstSlot, UUID second, int secondBox, int secondSlot) {
		return sendAction("échange PC <-> PC", () -> buildPacket("SwapPCPokemonPacket",
				first, newPosition(CLS_PC_POSITION, firstBox, firstSlot),
				second, newPosition(CLS_PC_POSITION, secondBox, secondSlot)));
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

	// -------- recherche des classes de paquets (dans le fichier .jar de Cobblemon si le nom a changé)

	private static final Map<String, List<String>> JAR_CLASS_CACHE = new HashMap<>();

	/**
	 * Classes de Cobblemon (hors classes internes) sous un dossier de son .jar, par exemple
	 * « com.cobblemon.mod.common.client.gui. ». Sert à retrouver des classes dont le nom a pu changer.
	 */
	static List<String> jarClasses(String packagePrefix, boolean directOnly) {
		String cacheKey = packagePrefix + directOnly;
		List<String> cached = JAR_CLASS_CACHE.get(cacheKey);
		if (cached != null) {
			return cached;
		}
		List<String> found = new ArrayList<>();
		try {
			Class<?> pcScreen = Class.forName(PC_SCREEN_CLASS);
			var source = pcScreen.getProtectionDomain().getCodeSource();
			if (source != null) {
				java.nio.file.Path path = java.nio.file.Path.of(source.getLocation().toURI());
				try (JarFile jar = new JarFile(path.toFile())) {
					String prefix = packagePrefix.replace('.', '/');
					for (JarEntry entry : Collections.list(jar.entries())) {
						String n = entry.getName();
						if (n.startsWith(prefix) && n.endsWith(".class") && !n.contains("$")
								&& !(directOnly && n.indexOf('/', prefix.length()) >= 0)) {
							found.add(n.substring(0, n.length() - ".class".length()).replace('/', '.'));
						}
					}
				}
			}
		} catch (Throwable t) {
			note("Lecture du .jar de Cobblemon impossible : " + t);
		}
		Collections.sort(found);
		JAR_CLASS_CACHE.put(packagePrefix + directOnly, found);
		return found;
	}

	/** Liste des classes de paquets « serveur » de Cobblemon. */
	private static List<String> packetIndex() {
		return jarClasses(PKG_SERVER_PACKETS, false);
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
		for (String full : packetIndex()) {
			if (full.endsWith("." + simpleName)) {
				return Class.forName(full);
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
	 * Construit un paquet Cobblemon en associant chaque paramètre du constructeur au bon objet
	 * (par type, dans l'ordre : le 1er identifiant, la 1re position, le 2e identifiant, la 2e position...).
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
		int[] ivsBase = new int[6];
		int[] evs = new int[6];
		Arrays.fill(ivs, -1);
		Arrays.fill(ivsBase, -1);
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
					int base = statValue(ivObj, stat);
					ivsBase[i] = base;
					ivs[i] = base < 0 ? -1 : effectiveIv(ivObj, stat, base);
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
				heldItem, ivs, ivsBase, evs, moves);
	}

	/**
	 * IV réellement utilisé par le jeu : celui qui tient compte de l'entraînement poussé (cristaux, /pokebuilder...).
	 * On cherche une méthode « getEffective... » sur l'objet des IV, sinon une table d'IV entraînés.
	 */
	private static int effectiveIv(Object ivs, Object stat, int base) {
		if (ivs == null) {
			return base;
		}
		for (Method m : ivs.getClass().getMethods()) {
			if (m.getName().startsWith("getEffective") && m.getParameterCount() == 1
					&& m.getParameterTypes()[0].isInstance(stat)) {
				try {
					Object value = m.invoke(ivs, stat);
					if (value instanceof Number n) {
						return n.intValue();
					}
				} catch (Throwable ignored) {
					// on essaie autre chose
				}
			}
		}
		for (Method m : ivs.getClass().getMethods()) {
			if (m.getParameterCount() == 0 && Map.class.isAssignableFrom(m.getReturnType())
					&& m.getName().toLowerCase(Locale.ROOT).contains("hypertrain")) {
				try {
					if (m.invoke(ivs) instanceof Map<?, ?> map && map.get(stat) instanceof Number n) {
						return n.intValue();
					}
				} catch (Throwable ignored) {
					// on garde la valeur de base
				}
			}
		}
		return base;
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

	/** Objet RenderablePokemon (espèce + aspects) d'un Pokémon, utilisé pour dessiner son modèle 3D. */
	static Object renderableOf(Object pokemon) {
		Object direct = callOrNull(pokemon, "asRenderablePokemon");
		if (direct != null) {
			return direct;
		}
		try {
			Class<?> cls = Class.forName("com.cobblemon.mod.common.pokemon.RenderablePokemon");
			Object species = callOrNull(pokemon, "getSpecies");
			Object aspects = callOrNull(pokemon, "getAspects");
			for (Constructor<?> k : cls.getConstructors()) {
				Class<?>[] types = k.getParameterTypes();
				if (types.length == 2 && types[0].isInstance(species) && types[1].isInstance(aspects)) {
					return k.newInstance(species, aspects);
				}
			}
		} catch (Throwable t) {
			note("RenderablePokemon impossible à créer : " + t);
		}
		return null;
	}

	// -------------------------------------------------------------- diagnostic

	/** Texte à coller dans la conversation pour comprendre un problème (copié par le bouton « Copier diagnostic »). */
	static String diagnostic(Object screen, PokemonInfo selected) {
		StringBuilder sb = new StringBuilder("=== Diagnostic PokéIsland PC UI ===\n");
		sb.append("Cobblemon ").append(modVersion("cobblemon"))
				.append(" | Minecraft ").append(modVersion("minecraft"))
				.append(" | mod ").append(modVersion("pokeisland_pcui")).append('\n');
		sb.append("Écran : ").append(screen == null ? "null" : screen.getClass().getName()).append('\n');
		sb.append("Propriétés de l'écran : ").append(propertyNames(screen)).append('\n');

		Object screenParty = prop(screen, "party");
		sb.append("Équipe (écran) : ").append(describe(screenParty)).append(" ; cases : ")
				.append(describeSlots(findSlots(screenParty))).append('\n');
		try {
			Object storageParty = prop(clientStorage(), "myParty");
			sb.append("Équipe (stockage) : ").append(describe(storageParty)).append(" ; cases : ")
					.append(describeSlots(findSlots(storageParty))).append('\n');
		} catch (Throwable t) {
			sb.append("Équipe (stockage) : erreur ").append(t).append('\n');
		}
		sb.append("Équipe lue depuis : ").append(partySource).append(" ; erreur : ").append(partyError).append('\n');

		Object screenPc = prop(screen, "pc");
		sb.append("PC (écran) : ").append(describe(screenPc)).append('\n');
		sb.append("Erreur PC : ").append(lastError).append('\n');
		sb.append("Modèles 3D : ").append(ModelRenderer.status()).append('\n');

		List<String> packets = new ArrayList<>();
		for (String full : packetIndex()) {
			if (full.startsWith(PKG_PACKETS)) {
				packets.add(full.substring(PKG_SERVER_PACKETS.length()));
			}
		}
		sb.append("Paquets serveur de stockage (").append(packets.size()).append(") : ").append(packets).append('\n');
		for (String full : packetIndex()) {
			String simple = full.substring(full.lastIndexOf('.') + 1);
			if (full.startsWith(PKG_PACKETS) && (simple.contains("Move") || simple.contains("Swap"))) {
				try {
					sb.append("  ").append(simple).append(" : ").append(Arrays.toString(Class.forName(full).getConstructors())).append('\n');
				} catch (Throwable t) {
					sb.append("  ").append(simple).append(" : illisible (").append(t).append(")\n");
				}
			}
		}

		if (selected != null) {
			sb.append("--- Pokémon sélectionné : ").append(selected.displayName()).append(" ---\n");
			sb.append(selected.debug()).append('\n');
			Object ivs = callOrNull(selected.handle(), "getIvs");
			sb.append("Objet IV : ").append(describe(ivs)).append('\n');
			if (ivs != null) {
				Set<String> names = new TreeSet<>();
				for (Method m : ivs.getClass().getMethods()) {
					if (m.getDeclaringClass() != Object.class && m.getParameterCount() <= 1) {
						names.add(m.getName() + "/" + m.getParameterCount());
					}
				}
				sb.append("Méthodes de l'objet IV : ").append(names).append('\n');
			}
			Details d = readDetails(selected.handle());
			sb.append("IV effectifs ").append(Arrays.toString(d.ivs())).append(" | IV de base ")
					.append(Arrays.toString(d.ivsBase())).append(" | EV ").append(Arrays.toString(d.evs())).append('\n');
		} else {
			sb.append("(Aucun Pokémon sélectionné : clique sur un Pokémon avant de copier pour inclure ses IV)\n");
		}

		sb.append("Erreurs récentes :\n");
		for (String e : RECENT_ERRORS) {
			sb.append("  ").append(e).append('\n');
		}
		return sb.toString();
	}

	private static String describe(Object o) {
		return o == null ? "null" : o.getClass().getName();
	}

	private static String describeSlots(List<?> slots) {
		if (slots == null) {
			return "introuvables";
		}
		int filled = 0;
		for (Object o : slots) {
			if (o != null) {
				filled++;
			}
		}
		return slots.size() + " cases dont " + filled + " Pokémon";
	}

	private static String modVersion(String id) {
		try {
			return FabricLoader.getInstance().getModContainer(id)
					.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
		} catch (Throwable t) {
			return "?";
		}
	}

	/** Propriétés (getX / champs) propres à Cobblemon d'un objet : sert à retrouver les bons noms. */
	private static String propertyNames(Object o) {
		if (o == null) {
			return "null";
		}
		Set<String> names = new TreeSet<>();
		for (Method m : o.getClass().getMethods()) {
			String n = m.getName();
			if (m.getParameterCount() == 0 && m.getDeclaringClass().getName().startsWith("com.cobblemon")
					&& (n.startsWith("get") || n.startsWith("is"))) {
				names.add(n);
			}
		}
		for (Field f : o.getClass().getDeclaredFields()) {
			if (!Modifier.isStatic(f.getModifiers())) {
				names.add("champ:" + f.getName());
			}
		}
		return names.toString();
	}

	// ------------------------------------------------------------------ outils

	private static void note(String message) {
		if (RECENT_ERRORS.size() >= 12) {
			RECENT_ERRORS.remove(0);
		}
		RECENT_ERRORS.add(message);
	}

	private static void fail(String what, Throwable t) {
		Throwable cause = t instanceof InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : t;
		note(what + " : " + cause);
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

	private static final Map<String, Optional<Method>> METHOD_CACHE = new HashMap<>();

	/** Cherche (et mémorise) une méthode publique sans argument ; null si elle n'existe pas. */
	private static Method findMethod(Class<?> cls, String name) {
		String key = cls.getName() + "#" + name;
		Optional<Method> cached = METHOD_CACHE.get(key);
		if (cached != null) {
			return cached.orElse(null);
		}
		Method found = null;
		for (Method m : cls.getMethods()) {
			if (m.getName().equals(name) && m.getParameterCount() == 0) {
				found = m;
				break;
			}
		}
		if (found != null) {
			try {
				found.setAccessible(true);
			} catch (RuntimeException ignored) {
				// pas grave, la méthode est publique
			}
		}
		METHOD_CACHE.put(key, Optional.ofNullable(found));
		return found;
	}

	/** Appelle une méthode sans argument par son nom. Lève une erreur détaillée si elle n'existe pas. */
	private static Object call(Object target, String name) throws Exception {
		if (target == null) {
			throw new IllegalStateException("objet vide avant l'appel de " + name + "()");
		}
		Method m = findMethod(target.getClass(), name);
		if (m == null) {
			StringBuilder sb = new StringBuilder();
			for (Method other : target.getClass().getMethods()) {
				if (other.getParameterCount() == 0 && other.getDeclaringClass() != Object.class) {
					sb.append(other.getName()).append(' ');
				}
			}
			throw new NoSuchMethodException(target.getClass().getName() + "#" + name
					+ "() introuvable. Méthodes disponibles : " + sb);
		}
		return m.invoke(target);
	}

	private static Object callOrNull(Object target, String name) {
		if (target == null) {
			return null;
		}
		Method m = findMethod(target.getClass(), name);
		if (m == null) {
			return null;
		}
		try {
			return m.invoke(target);
		} catch (Throwable t) {
			return null;
		}
	}

	/** Lit une propriété Kotlin d'un objet : getX(), isX() ou champ x. null si introuvable. */
	private static Object prop(Object target, String name) {
		if (target == null) {
			return null;
		}
		String cap = Character.toUpperCase(name.charAt(0)) + name.substring(1);
		Object value = callOrNull(target, "get" + cap);
		if (value != null) {
			return value;
		}
		value = callOrNull(target, "is" + cap);
		if (value != null) {
			return value;
		}
		for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
			try {
				Field f = c.getDeclaredField(name);
				f.setAccessible(true);
				Object fieldValue = f.get(target);
				if (fieldValue != null) {
					return fieldValue;
				}
			} catch (Throwable ignored) {
				// on remonte à la classe parente
			}
		}
		return null;
	}
}
