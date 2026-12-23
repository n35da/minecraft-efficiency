package org.texboobcat.tessellate.mixin.accessor;

import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.world.level.PotentialCalculator$PointCharge")
public interface PointChargeAccessor {

    @Accessor("pos")
    BlockPos tessellate$pos();

    @Accessor("charge")
    double tessellate$charge();
}
