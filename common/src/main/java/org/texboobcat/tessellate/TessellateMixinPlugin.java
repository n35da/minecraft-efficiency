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
        if (present("de/ambertation/wover/block/api/redstone/DiscoNetworks.class")) {
            mixins.add("compat.WorldWeaverDiscoNetworksLockMixin");
        }
        if (present("de/ambertation/wover/challenge/impl/ChallengeRuns.class")) {
            mixins.add("compat.WorldWeaverChallengeRunsMixin");
        }
        return mixins;
    }

    // The plugin's own class loader may not see mod jars (on Fabric it does not: the modded smoke
    // test at c79a9fd logged no Waystones or WorldWeaver fix), so ask Mixin's service first,
    // which reads classes the way the transformer does, then the context and own loaders.
    private static boolean present(String resource) {
        try (java.io.InputStream in = org.spongepowered.asm.service.MixinService.getService()
                .getResourceAsStream(resource)) {
            if (in != null) {
                return true;
            }
        } catch (java.io.IOException | RuntimeException ignored) {
            // fall through to the class loaders
        }
        for (ClassLoader loader : new ClassLoader[] {Thread.currentThread().getContextClassLoader(),
                TessellateMixinPlugin.class.getClassLoader()}) {
            if (loader != null && loader.getResource(resource) != null) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                         IMixinInfo mixinInfo) {
    }

    // One line per fix for another mod, so a report shows that it applied (review-mt24 T3).
    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                          IMixinInfo mixinInfo) {
        if (mixinClassName.contains(".compat.")) {
            org.slf4j.LoggerFactory.getLogger("Tessellate").info("Compatibility fix {} applied to {}",
                mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1), targetClassName);
        }
    }
}
