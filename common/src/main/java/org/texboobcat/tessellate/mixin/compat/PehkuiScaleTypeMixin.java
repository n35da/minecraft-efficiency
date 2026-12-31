package org.texboobcat.tessellate.mixin.compat;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.tessellate.compat.PehkuiScaleIndex;

// Numbers Pehkui's scale types for PehkuiEntityMixin.
@Pseudo
@Mixin(targets = "virtuoel.pehkui.api.ScaleType", remap = false)
public abstract class PehkuiScaleTypeMixin implements PehkuiScaleIndex {

    @Unique
    private final int tessellate$scaleIndex = NEXT.getAndIncrement();

    @Override
    public int regionalScaleIndex() {
        return this.tessellate$scaleIndex;
    }
}
