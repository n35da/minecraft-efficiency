package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Some mods add a plain collection to every level with a mixin, then change it from entity
 * ticks and iterate it from {@code Level.getEntities}. Region workers do both at once, so the
 * iteration throws {@code ConcurrentModificationException} and Tessellate falls back to serial
 * ticking. When the level loads, before any region ticks, such a set is swapped for a
 * concurrent one with the same contents; its users only add, remove and iterate.
 */
public final class ModLevelState {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Mod id and the end of the mixin field's name, as the mod declares it. */
    record KnownSet(String modId, String fieldSuffix, String description) {
        boolean matches(String fieldName) {
            return fieldName.contains(modId) && fieldName.endsWith(fieldSuffix);
        }
    }

    // Naturalist 2.0.7: LevelMixin.naturalist$mobParts, iterated in getEntities (whales,
    // sharks); a whale on one worker crashed the iteration on another in a PC soak run.
    static final List<KnownSet> KNOWN = List.of(
        new KnownSet("naturalist", "mobParts", "Naturalist's level mob-part set"));

    private ModLevelState() {
    }

    /** Returns how many sets were made concurrent on this level object. */
    public static int makeConcurrent(Object level) {
        int changed = 0;
        for (Class<?> c = level.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                KnownSet known = knownFor(field);
                if (known != null && replaceSet(level, field)) {
                    LOGGER.info("tessellate: made {} concurrent", known.description());
                    changed++;
                }
            }
        }
        return changed;
    }

    private static KnownSet knownFor(Field field) {
        if (Modifier.isStatic(field.getModifiers()) || !Set.class.isAssignableFrom(field.getType())) {
            return null;
        }
        for (KnownSet known : KNOWN) {
            if (known.matches(field.getName())) {
                return known;
            }
        }
        return null;
    }

    static boolean replaceSet(Object owner, Field field) {
        try {
            field.setAccessible(true);
            Object current = field.get(owner);
            if (!(current instanceof Set<?> set) || current instanceof ConcurrentHashMap.KeySetView) {
                return false;
            }
            Set<Object> concurrent = ConcurrentHashMap.newKeySet();
            concurrent.addAll(set);
            if (!field.getType().isInstance(concurrent)) {
                return false;
            }
            field.set(owner, concurrent);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("tessellate: could not make {}.{} concurrent; that mod may force serial "
                + "ticking", field.getDeclaringClass().getSimpleName(), field.getName(), e);
            return false;
        }
    }
}
