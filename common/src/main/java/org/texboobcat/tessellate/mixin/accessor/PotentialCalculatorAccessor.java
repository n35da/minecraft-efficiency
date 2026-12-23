package org.texboobcat.tessellate.mixin.accessor;

import java.util.List;
import net.minecraft.world.level.PotentialCalculator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(PotentialCalculator.class)
public interface PotentialCalculatorAccessor {

    // Elements are PotentialCalculator$PointCharge; read them through PointChargeAccessor.
    @SuppressWarnings("rawtypes")
    @Accessor("charges")
    List tessellate$charges();
}
