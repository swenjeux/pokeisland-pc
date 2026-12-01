package fr.pokeisland.pcui.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import fr.pokeisland.pcui.PokeIslandPcUi;
import net.minecraft.client.gui.GuiGraphics;
import org.joml.Quaternionf;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;

/**
 * Affiche le modèle 3D d'un Pokémon dans une case, en réutilisant la fonction de dessin de Cobblemon
 * (drawProfilePokemon). Comme le reste, elle est retrouvée par réflexion dans le .jar de Cobblemon.
 *
 * Si quelque chose ne va pas, le mod se désactive tout seul après 3 échecs de suite et les cases
 * reviennent à l'affichage texte. Le bouton « Modèles » du panneau permet de les (ré)activer à la main.
 */
final class ModelRenderer {
	private static boolean enabled = true;
	private static boolean resolved;
	private static boolean failed;
	private static int failures;
	private static String problem;
	private static Method drawMethod;
	private static Object poseProfile;
	private static Constructor<?> stateConstructor;
	/** Un « état d'animation » par Pokémon affiché (comme le fait le PC de Cobblemon). */
	private static final Map<Object, Object> STATES = new HashMap<>();

	private ModelRenderer() {
	}

	static boolean enabled() {
		return enabled && !failed;
	}

	/** Bouton « Modèles » : active ou désactive l'affichage 3D (et retente après une panne). */
	static void toggle() {
		if (failed) {
			failed = false;
			failures = 0;
			enabled = true;
		} else {
			enabled = !enabled;
		}
	}

	static String status() {
		return (enabled ? "activés" : "désactivés") + (failed ? " (arrêtés après des erreurs)" : "")
				+ " ; méthode = " + (drawMethod == null ? (resolved ? "introuvable" : "pas encore cherchée") : drawMethod)
				+ " ; dernier problème = " + problem;
	}

	/** Retrouve drawProfilePokemon(RenderablePokemon, PoseStack, Quaternionf, [PoseType], état, float, float). */
	private static void resolve() throws Exception {
		resolved = true;
		Class<?> renderable = Class.forName("com.cobblemon.mod.common.pokemon.RenderablePokemon");
		Class<?> stateClass = Class.forName("com.cobblemon.mod.common.client.render.models.blockbench.FloatingState");
		stateConstructor = stateClass.getConstructor();
		ClassLoader loader = renderable.getClassLoader();
		Method best = null;
		for (String name : CobblemonBridge.jarClasses("com.cobblemon.mod.common.client.gui.", true)) {
			Method[] methods;
			try {
				methods = Class.forName(name, false, loader).getDeclaredMethods();
			} catch (Throwable t) {
				continue;
			}
			for (Method m : methods) {
				if (!m.getName().equals("drawProfilePokemon") || !Modifier.isStatic(m.getModifiers())) {
					continue;
				}
				Class<?>[] types = m.getParameterTypes();
				if (types.length > 0 && types[0] == renderable && suitable(types, stateClass)
						&& (best == null || types.length < best.getParameterCount())) {
					best = m;
				}
			}
		}
		if (best == null) {
			throw new NoSuchMethodException("drawProfilePokemon(RenderablePokemon, ...) introuvable dans Cobblemon");
		}
		best.setAccessible(true);
		for (Class<?> t : best.getParameterTypes()) {
			if (t.isEnum()) {
				for (Object constant : t.getEnumConstants()) {
					if (((Enum<?>) constant).name().equals("PROFILE")) {
						poseProfile = constant;
					}
				}
			}
		}
		drawMethod = best;
	}

	/** On n'utilise la méthode que si on sait fournir chacun de ses paramètres. */
	private static boolean suitable(Class<?>[] types, Class<?> stateClass) {
		int floats = 0;
		for (int i = 1; i < types.length; i++) {
			Class<?> t = types[i];
			if (t == float.class) {
				floats++;
			} else if (t != PoseStack.class && t != Quaternionf.class
					&& !(t.isEnum() && t.getSimpleName().equals("PoseType"))
					&& t != stateClass && !t.getName().endsWith("PosableState")) {
				return false;
			}
		}
		return floats == 2;
	}

	/**
	 * Dessine le modèle du Pokémon dans la zone (x, y, w, h), coupé aux bords de la zone.
	 *
	 * @param stateKey identifiant de l'état d'animation (le même Pokémon garde le même état d'une image à l'autre)
	 * @return true si le modèle a été dessiné ; sinon l'appelant dessine la version texte
	 */
	static boolean draw(GuiGraphics g, PokemonInfo info, Object stateKey, int x, int y, int w, int h) {
		if (!enabled || failed || info == null || info.handle() == null) {
			return false;
		}
		boolean scissor = false;
		g.pose().pushPose();
		try {
			if (!resolved) {
				resolve();
			}
			Object renderable = CobblemonBridge.renderableOf(info.handle());
			if (renderable == null) {
				return false;
			}
			Object state = STATES.get(stateKey);
			if (state == null) {
				if (STATES.size() > 300) {
					STATES.clear();
				}
				state = stateConstructor.newInstance();
				STATES.put(stateKey, state);
			}

			float size = Math.min(w - 4, h - 4);
			float centerX = x + w / 2.0F;
			float top = y + 2 + size * 0.12F;
			float scale = size * 0.40F;
			Quaternionf rotation = new Quaternionf().rotateXYZ((float) Math.toRadians(13.0), (float) Math.toRadians(35.0), 0.0F);

			Class<?>[] types = drawMethod.getParameterTypes();
			Object[] args = new Object[types.length];
			int floatIndex = 0;
			for (int i = 0; i < types.length; i++) {
				Class<?> t = types[i];
				if (i == 0) {
					args[i] = renderable;
				} else if (t == PoseStack.class) {
					args[i] = g.pose();
				} else if (t == Quaternionf.class) {
					args[i] = rotation;
				} else if (t.isEnum()) {
					args[i] = poseProfile;
				} else if (t == float.class) {
					args[i] = floatIndex++ == 0 ? 0.0F : scale; // d'abord partialTicks, puis l'échelle
				} else {
					args[i] = state;
				}
			}

			g.flush();
			g.enableScissor(x + 2, y + 2, x + w - 2, y + h - 2);
			scissor = true;
			RenderSystem.enableDepthTest();
			g.pose().translate(0.0F, 0.0F, 60.0F); // devant le fond de la case, derrière les textes (z + 120)
			g.pose().translate(centerX, top, 0.0F);
			drawMethod.invoke(null, args);
			g.flush();
			failures = 0;
			return true;
		} catch (Throwable t) {
			Throwable cause = t instanceof InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : t;
			problem = cause.toString();
			failures++;
			if (failures >= 3 || !resolved || drawMethod == null) {
				failed = true;
				PokeIslandPcUi.LOGGER.error("[PokéIsland PC UI] Modèles 3D désactivés : {}", problem, cause);
			}
			return false;
		} finally {
			if (scissor) {
				g.disableScissor();
			}
			g.pose().popPose();
		}
	}
}
