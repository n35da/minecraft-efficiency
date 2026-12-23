package org.texboobcat.tessellate.diag;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Other mods' wrappers and redirects merged into a class, read from the {@code @MixinMerged}
 * annotation Mixin puts on every merged method (runtime retention). Tessellate skips the
 * original call on its parallel paths, so such a wrapper may not run there; the startup log
 * names them so an admin can tell which mods also change the level tick (review-mt23 R3). It
 * names the mixin and its handler, not the call it wraps.
 */
public final class MixinNeighbours {

    private static final String MERGED = "org.spongepowered.asm.mixin.transformer.meta.MixinMerged";
    private static final List<String> PREFIXES =
        List.of("wrapOperation$", "redirect$", "wrapWithCondition$");

    private MixinNeighbours() {
    }

    /** "mixin class#handler" for each wrapper merged into {@code type} by a mixin outside ownPrefix. */
    public static List<String> wrappers(Class<?> type, String ownPrefix) {
        List<String> found = new ArrayList<>();
        for (Method method : type.getDeclaredMethods()) {
            if (PREFIXES.stream().noneMatch(method.getName()::startsWith)) {
                continue;
            }
            String mixin = mergedFrom(method);
            if (mixin != null && !mixin.startsWith(ownPrefix)) {
                found.add(mixin + "#" + method.getName());
            }
        }
        found.sort(null);
        return found;
    }

    // The mixin that merged this method, or null if it carries no readable annotation.
    private static String mergedFrom(Method method) {
        for (Annotation annotation : method.getDeclaredAnnotations()) {
            if (MERGED.equals(annotation.annotationType().getName())) {
                try {
                    return String.valueOf(annotation.annotationType().getMethod("mixin")
                        .invoke(annotation));
                } catch (ReflectiveOperationException | RuntimeException e) {
                    return null;
                }
            }
        }
        return null;
    }
}
