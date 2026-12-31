package org.texboobcat.tessellate.api;

import java.util.Collection;

/** Internal bridge for Tessellate configuration; not part of the compatibility API. */
public final class TessellateApiInternal {

    private TessellateApiInternal() {
    }

    public static void configureMainThreadEntities(Collection<String> entityIds) {
        TessellateApi.configureMainThreadEntities(entityIds);
    }

    public static void configureRemoteMainThreadEntities(Collection<String> entityIds) {
        TessellateApi.configureRemoteMainThreadEntities(entityIds);
    }

    public static void configureMainThreadBlockEntities(Collection<String> blockEntityIds) {
        TessellateApi.configureMainThreadBlockEntities(blockEntityIds);
    }

    public static java.util.List<String> unregisteredConfiguredBlockEntities() {
        return TessellateApi.unregisteredConfiguredBlockEntities();
    }

    public static void configureRemoteMainThreadBlockEntities(Collection<String> blockEntityIds) {
        TessellateApi.configureRemoteMainThreadBlockEntities(blockEntityIds);
    }

    public static boolean requiresMainThreadBlockTick(net.minecraft.world.level.block.Block block) {
        return TessellateApi.requiresMainThreadBlockTick(block)
            || org.texboobcat.tessellate.compat.CreateClasses.onMainThread(block);
    }

    /** Whether mainThreadBlockEntities names this mod whole, as "modid:*". */
    public static boolean namesWholeModBlocks(String modId) {
        return TessellateApi.configuredBlockEntityNamespaces().contains(modId);
    }
}
