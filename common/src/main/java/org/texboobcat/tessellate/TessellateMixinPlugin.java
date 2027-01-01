package org.texboobcat.tessellate;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.texboobcat.tessellate.compat.PerThreadFields;
import org.texboobcat.tessellate.compat.SharedCollections;

// Adds test-only mixins (package org.texboobcat.tessellate.mixin) when the GameTest runs ask for
// them with -Dtessellate.testProbes=true, so real servers never carry them (review-mt23 R6).
public final class TessellateMixinPlugin implements IMixinConfigPlugin {

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        List<String> mixins = new java.util.ArrayList<>();
        if (Boolean.getBoolean("tessellate.testProbes")) {
            mixins.add("diag.LevelTicksWrapperProbeMixin");
        }
        if (present("com/simibubi/create/content/trains/track/TrackPropagator.class")) {
            mixins.add("compat.CreateBlockEntityRemovalMixin");
            mixins.add("compat.CreateRailRemovalMixin");
        }
        if (present("com/bawnorton/neruina/handler/TickHandler.class")) {
            mixins.add("compat.NeruinaTickHandlerMixin");
        }
        if (present("dev/latvian/mods/kubejs/event/EventHandlerContainer.class")) {
            mixins.add("compat.KubeJsEventMixin");
        }
        if (present("virtuoel/pehkui/api/ScaleType.class")) {
            mixins.add("compat.PehkuiScaleTypeMixin");
            mixins.add("compat.PehkuiEntityMixin");
        }
        if (SharedCollections.GUARDED.keySet().stream()
                .anyMatch(name -> present(name.replace('.', '/') + ".class"))) {
            mixins.add("compat.SharedCollectionsMixin");
        }
        mixins.add("compat.PerThreadNotesMixin");
        if (present("xaero/pac/common/server/core/ServerCore.class")) {
            mixins.add("compat.PerThreadFieldsMixin");
            mixins.add("compat.PerThreadFieldsGameMixin");
            mixins.add("compat.PerThreadFieldsGetterMixin");
        }
        return mixins;
    }

    public static boolean present(String classFile) {
        return TessellateMixinPlugin.class.getClassLoader().getResource(classFile) != null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                         IMixinInfo mixinInfo) {
        if (mixinClassName.endsWith(SHARED_COLLECTIONS)) {
            List<String> names = SharedCollections.GUARDED.getOrDefault(targetClassName, List.of());
            List<String> missing = SharedCollections.missing(targetClass, names);
            List<String> left = SharedCollections.guard(targetClass, names);
            left.removeAll(missing);
            recordCompatCheck(targetClassName, () -> {
                if (!missing.isEmpty()) {
                    org.slf4j.LoggerFactory.getLogger("tessellate").info(
                        "tessellate: this version of {} has no {} to guard", targetClassName,
                        missing);
                }
                return left;
            });
        }
    }

    private static final String SHARED_COLLECTIONS = ".SharedCollectionsMixin";
    private static final String PER_THREAD_FIELDS = ".PerThreadFields";

    // Fixes for other mods: keep the merged class so the startup report can check, once the class
    // is fully transformed, that every handler is really called (review-mt24 U1). Mixin merges a
    // handler even when require = 0 finds nothing to wrap, so the handler's presence proves nothing.
    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                          IMixinInfo mixinInfo) {
        if (mixinClassName.endsWith(".PerThreadNotesMixin")) {
            int notes = PerThreadFields.rewriteNotesIn(targetClass);
            if (notes > 0) {
                org.slf4j.LoggerFactory.getLogger("tessellate").info(
                    "tessellate: each thread has its own of what mods note in {} ({} uses)",
                    targetClassName, notes);
            }
            return;
        }
        if (mixinClassName.contains(PER_THREAD_FIELDS)) {
            // By now the class holds the code of every mod's mixins.
            int uses = PerThreadFields.rewrite(targetClass);
            recordCompatCheck(targetClassName,
                () -> uses > 0 ? List.of() : List.of("notes kept per thread"));
            return;
        }
        if (mixinClassName.contains(".compat.") && !mixinClassName.endsWith(SHARED_COLLECTIONS)) {
            recordCompatTarget(targetClassName, targetClass);
        }
    }

    // Shared through the system properties, a java.base map of java.base suppliers, because the
    // game classes that read it may not see this class (loaders differ between platforms).
    public static final String COMPAT_CHECKS = "tessellate.compatChecks";

    public static void recordCompatTarget(String targetClassName, ClassNode targetClass) {
        recordCompatCheck(targetClassName, () -> handlersWithoutCalls(targetClass));
    }

    @SuppressWarnings("unchecked")
    private static void recordCompatCheck(String targetClassName,
            java.util.function.Supplier<List<String>> check) {
        java.util.Map<String, java.util.function.Supplier<List<String>>> checks;
        synchronized (System.getProperties()) {
            checks = (java.util.Map<String, java.util.function.Supplier<List<String>>>)
                System.getProperties().computeIfAbsent(COMPAT_CHECKS,
                    key -> new java.util.concurrent.ConcurrentHashMap<>());
        }
        checks.put(targetClassName, check);
    }

    // Names of Tessellate handlers in the class that nothing calls.
    static List<String> handlersWithoutCalls(ClassNode node) {
        java.util.Set<String> handlers = new java.util.TreeSet<>();
        for (org.objectweb.asm.tree.MethodNode method : node.methods) {
            if (method.name.contains("tessellate$")) {
                handlers.add(method.name);
            }
        }
        for (org.objectweb.asm.tree.MethodNode method : node.methods) {
            for (org.objectweb.asm.tree.AbstractInsnNode insn : method.instructions) {
                removeCalled(handlers, node.name, insn);
            }
        }
        return List.copyOf(handlers);
    }

    private static void removeCalled(java.util.Set<String> handlers, String owner,
                                     org.objectweb.asm.tree.AbstractInsnNode insn) {
        if (insn instanceof org.objectweb.asm.tree.MethodInsnNode call) {
            if (call.owner.equals(owner)) {
                handlers.remove(call.name);
            }
        } else if (insn instanceof org.objectweb.asm.tree.InvokeDynamicInsnNode indy) {
            for (Object arg : indy.bsmArgs) {
                if (arg instanceof org.objectweb.asm.Handle handle && handle.getOwner().equals(owner)) {
                    handlers.remove(handle.getName());
                }
            }
        }
    }
}
