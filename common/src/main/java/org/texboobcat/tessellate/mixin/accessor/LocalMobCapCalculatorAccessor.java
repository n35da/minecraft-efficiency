package org.texboobcat.tessellate.mixin.accessor;

import java.util.Map;
import net.minecraft.world.level.LocalMobCapCalculator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LocalMobCapCalculator.class)
public interface LocalMobCapCalculatorAccessor {

    // Keys are ServerPlayer, values LocalMobCapCalculator$MobCounts (read through
    // MobCountsAccessor).
    @SuppressWarnings("rawtypes")
    @Accessor("playerMobCounts")
    Map tessellate$playerMobCounts();
}
