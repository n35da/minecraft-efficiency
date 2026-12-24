package org.texboobcat.tessellate.fabric;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

// Adds the mixins (package org.texboobcat.tessellate.fabric.mixin) for other mods only when
// that mod is installed, so a server without it does
// not log a missing-class warning for every @Pseudo target.
public final class TessellateFabricMixinPlugin implements IMixinConfigPlugin {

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
        return FabricLoader.getInstance().isModLoaded("reborncore")
            ? List.of("RebornChunkListenersLockMixin")
            : List.of();
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                         IMixinInfo mixinInfo) {
    }

    // Kept for the startup report of fixes for other mods (review-mt24 T3, U1).
    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                          IMixinInfo mixinInfo) {
        if (mixinClassName.endsWith(".RebornChunkListenersLockMixin")) {
            org.texboobcat.tessellate.TessellateMixinPlugin.recordCompatTarget(targetClassName,
                targetClass);
        }
    }
}
