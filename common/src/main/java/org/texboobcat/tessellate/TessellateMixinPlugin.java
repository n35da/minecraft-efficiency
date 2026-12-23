package org.texboobcat.tessellate;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

// Adds test-only mixins (package org.texboobcat.tessellate.mixin) when the GameTest runs ask for
// them with -Dtessellate.testProbes=true, so real servers never carry them (review-mt23 R6), and
// mixins into other mods only when that mod is installed.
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
        // Mixins into other mods, only when that mod's class is there (both loaders), so a server
        // without the mod logs no missing-class warning.
        if (present("net/blay09/mods/waystones/core/WarpPortalManager.class")) {
            mixins.add("compat.WaystonesPortalCooldownsMixin");
        }
        return mixins;
    }

    private static boolean present(String resource) {
        ClassLoader loader = TessellateMixinPlugin.class.getClassLoader();
        return loader != null && loader.getResource(resource) != null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                         IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                          IMixinInfo mixinInfo) {
    }
}
