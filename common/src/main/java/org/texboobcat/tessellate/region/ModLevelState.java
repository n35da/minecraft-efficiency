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

    // Field names already reported, so each is logged once however many levels load.
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    /** Returns how many sets were made concurrent on this level object. */
    public static int makeConcurrent(Object level) {
        return makeConcurrent(level, List.of());
    }

    /**
     * Makes the known sets and the configured fields concurrent, and logs once each other plain
     * collection that a mod added to the level (S13). Returns how many fields were replaced.
     */
    public static int makeConcurrent(Object level, List<String> configured) {
        int changed = 0;
        for (Class<?> c = level.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                changed += handle(level, field, configured) ? 1 : 0;
            }
        }
        return changed;
    }

    private static boolean handle(Object level, Field field, List<String> configured) {
        if (Modifier.isStatic(field.getModifiers())) {
            return false;
        }
        KnownSet known = knownFor(field);
        if (known != null) {
            boolean replaced = replaceSet(level, field);
            if (replaced) {
                LOGGER.info("tessellate: made {} concurrent", known.description());
            }
            return replaced;
        }
        if (configured.contains(field.getName())) {
            boolean replaced = replaceCollection(level, field);
            if (replaced) {
                LOGGER.info("tessellate: made level field {} concurrent (concurrentLevelFields)",
                    field.getName());
            }
            return replaced;
        }
        reportIfModCollection(level, field);
        return false;
    }

    // A mixin field's name carries a '$' (Mixin's convention, and its renaming of clashes);
    // vanilla's own fields never do.
    static boolean isModCollection(Field field, Object value) {
        if (!field.getName().contains("$") || value == null) {
            return false;
        }
        String type = value.getClass().getName();
        boolean plain = type.startsWith("java.util.") && !type.startsWith("java.util.concurrent.")
            || type.startsWith("it.unimi.dsi.fastutil.");
        // fastutil's collections and maps implement the java.util interfaces too.
        boolean collection = value instanceof java.util.Collection<?>
            || value instanceof java.util.Map<?, ?>;
        boolean unmodifiable = type.contains("Immutable") || type.contains("Unmodifiable");
        return plain && collection && !unmodifiable;
    }

    private static void reportIfModCollection(Object level, Field field) {
        try {
            field.setAccessible(true);
            Object value = field.get(level);
            if (isModCollection(field, value) && REPORTED.add(field.getName())) {
                LOGGER.info("tessellate: a mod's plain collection on the level: {} ({}). If that "
                    + "mod changes it from entities and serial fallbacks name it, add its name to "
                    + "compatibility.concurrentLevelFields", field.getName(),
                    value.getClass().getSimpleName());
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // A field we cannot read is one we cannot replace either; nothing to report.
        }
    }

    private static KnownSet knownFor(Field field) {
        if (!Set.class.isAssignableFrom(field.getType())) {
            return null;
        }
        for (KnownSet known : KNOWN) {
            if (known.matches(field.getName())) {
                return known;
            }
        }
        return null;
    }

    // A configured field: a Set or a Map, replaced only when the concurrent one fits the field
    // and holds the same contents (no null keys or values, which ConcurrentHashMap refuses).
    static boolean replaceCollection(Object owner, Field field) {
        if (Set.class.isAssignableFrom(field.getType())) {
            return replaceSet(owner, field);
        }
        if (!java.util.Map.class.isAssignableFrom(field.getType())) {
            LOGGER.warn("tessellate: concurrentLevelFields names {}, which is not a Set or a Map",
                field.getName());
            return false;
        }
        try {
            field.setAccessible(true);
            Object current = field.get(owner);
            if (!(current instanceof java.util.Map<?, ?> map) || current instanceof ConcurrentHashMap) {
                return false;
            }
            ConcurrentHashMap<Object, Object> concurrent = concurrentCopy(map);
            if (concurrent == null) {
                LOGGER.warn("tessellate: {} holds a null key or value; left as it is",
                    field.getName());
                return false;
            }
            if (!field.getType().isInstance(concurrent)) {
                return false;
            }
            field.set(owner, concurrent);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("tessellate: could not make {}.{} concurrent",
                field.getDeclaringClass().getSimpleName(), field.getName(), e);
            return false;
        }
    }

    // Null when the map holds a null key or value, which ConcurrentHashMap refuses.
    @javax.annotation.Nullable
    private static ConcurrentHashMap<Object, Object> concurrentCopy(java.util.Map<?, ?> map) {
        ConcurrentHashMap<Object, Object> copy = new ConcurrentHashMap<>();
        for (java.util.Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                return null;
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        return copy;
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
