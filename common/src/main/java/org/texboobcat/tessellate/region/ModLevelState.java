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
            Set<String> shipped = ClassFields.declaredInClassFile(c);
            for (Field field : c.getDeclaredFields()) {
                changed += handle(level, field, configured, shipped) ? 1 : 0;
            }
        }
        return changed;
    }

    // Whether a field was added by a mod: a field the class file as shipped does not declare.
    // When the class file cannot be read, a '$' in the name stands in: Mixin's convention and
    // its renaming of clashes put one there, and vanilla's own names never have one.
    static boolean addedByMod(Field field, @javax.annotation.Nullable Set<String> shipped) {
        return shipped != null ? !shipped.contains(field.getName()) : field.getName().contains("$");
    }

    private static boolean handle(Object level, Field field, List<String> configured,
                                  @javax.annotation.Nullable Set<String> shipped) {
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
        if (addedByMod(field, shipped)) {
            reportIfModCollection(level, field);
        }
        return false;
    }

    // A plain collection or map that two workers could not safely change together.
    static boolean isPlainCollection(@javax.annotation.Nullable Object value) {
        if (value == null) {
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
            if (isPlainCollection(value) && REPORTED.add(field.getName())) {
                LOGGER.info("tessellate: a mod's plain collection on the level: {} ({}). {}",
                    field.getName(), value.getClass().getSimpleName(), advice(value));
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

    // What an admin can do about a reported field (review-mt22 R4.1).
    static String advice(Object value) {
        if (replaceable(value)) {
            return "If serial fallbacks name it, add its name to "
                + "compatibility.concurrentLevelFields.";
        }
        return "Tessellate cannot replace this kind of collection; if serial fallbacks name it, "
            + "report it with the mod's name.";
    }

    // A Set, or a Map without an order to keep: what replaceCollection can swap.
    static boolean replaceable(Object value) {
        return value instanceof Set<?> && !(value instanceof java.util.SortedSet<?>)
                && !(value instanceof java.util.LinkedHashSet<?>)
            || value instanceof java.util.Map<?, ?> && !ordered(value);
    }

    private static boolean ordered(Object value) {
        String type = value.getClass().getName();
        return value instanceof java.util.SortedMap<?, ?> || value instanceof java.util.LinkedHashMap<?, ?>
            || type.contains("Linked") || type.contains("Sorted") || type.contains("RBTree")
            || type.contains("AVLTree");
    }

    // A configured field: a Set or a Map, replaced only when the concurrent one fits the field
    // and holds the same contents (no null keys or values, which ConcurrentHashMap refuses).
    static boolean replaceCollection(Object owner, Field field) {
        Object current;
        try {
            field.setAccessible(true);
            current = field.get(owner);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return refuse(field, "it cannot be read");
        }
        if (current instanceof ConcurrentHashMap<?, ?> || current instanceof ConcurrentHashMap.KeySetView<?, ?>) {
            return false;
        }
        Object concurrent = concurrentReplacement(field, current);
        if (concurrent == null) {
            return false;
        }
        try {
            field.set(owner, concurrent);
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return refuse(field, "it cannot be written");
        }
    }

    // The concurrent copy to put in the field, or null (logged) when it cannot be swapped.
    @javax.annotation.Nullable
    private static Object concurrentReplacement(Field field, @javax.annotation.Nullable Object current) {
        if (current == null || !replaceable(current)) {
            refuse(field, "it is not a Set or a Map, or it keeps an order that a concurrent one "
                + "would lose");
            return null;
        }
        Object concurrent = current instanceof Set<?> set ? concurrentCopy(set)
            : concurrentCopy((java.util.Map<?, ?>) current);
        if (concurrent == null) {
            refuse(field, "it holds a null, which a concurrent one cannot");
            return null;
        }
        if (!field.getType().isInstance(concurrent)) {
            refuse(field, "its declared type " + field.getType().getSimpleName()
                + " does not accept a concurrent one");
            return null;
        }
        return concurrent;
    }

    private static boolean refuse(Field field, String why) {
        LOGGER.warn("tessellate: concurrentLevelFields names {}, left as it is because {}",
            field.getName(), why);
        return false;
    }

    @javax.annotation.Nullable
    private static Set<Object> concurrentCopy(Set<?> set) {
        Set<Object> copy = ConcurrentHashMap.newKeySet();
        for (Object element : set) {
            if (element == null) {
                return null;
            }
            copy.add(element);
        }
        return copy;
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
