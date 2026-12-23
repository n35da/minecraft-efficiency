package org.texboobcat.tessellate.mixin.accessor;

import net.minecraft.world.entity.ai.navigation.PathNavigation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(PathNavigation.class)
public interface PathNavigationAccessor {

    @Accessor("hasDelayedRecomputation")
    void tessellate$setHasDelayedRecomputation(boolean value);
}
