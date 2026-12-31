package org.texboobcat.tessellate.mixin.compat;

import java.util.concurrent.atomic.AtomicReferenceArray;
import javax.annotation.Nullable;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.compat.PehkuiScaleIndex;

// Pehkui asks for every one of its scale types of every entity in every tick, each time from a
// locked hash map: about a tenth of an entity's tick in Homestead. An entity keeps the same data
// object for a type for its whole life (Pehkui keeps some of them this way too), so here it is
// remembered in an array. What Pehkui does with the scales is unchanged. Applied late, because
// Pehkui adds the method itself.
@Mixin(value = Entity.class, priority = 2000)
public abstract class PehkuiEntityMixin {

    @Unique
    @Nullable
    private volatile AtomicReferenceArray<Object> tessellate$scales;

    @Inject(method = "pehkui_getScaleData", at = @At("HEAD"), cancellable = true, remap = false,
        require = 0)
    private void tessellate$knownScale(@Coerce Object type, CallbackInfoReturnable<Object> cir) {
        AtomicReferenceArray<Object> known = this.tessellate$scales;
        int index = ((PehkuiScaleIndex) type).regionalScaleIndex();
        if (known != null && index < known.length()) {
            Object data = known.getAcquire(index);
            if (data != null) {
                cir.setReturnValue(data);
            }
        }
    }

    @Inject(method = "pehkui_getScaleData", at = @At("RETURN"), remap = false, require = 0)
    private void tessellate$rememberScale(@Coerce Object type, CallbackInfoReturnable<Object> cir) {
        int index = ((PehkuiScaleIndex) type).regionalScaleIndex();
        Object data = cir.getReturnValue();
        if (data == null || index >= PehkuiScaleIndex.MOST) {
            return;
        }
        AtomicReferenceArray<Object> known = this.tessellate$scales;
        if (known == null || index >= known.length()) {
            known = tessellate$growScales();
        }
        known.setRelease(index, data);
    }

    // Two threads may each make a longer array; a scale missing in the one that stays is looked
    // up again.
    @Unique
    private AtomicReferenceArray<Object> tessellate$growScales() {
        PehkuiScaleIndex.logOnce();
        AtomicReferenceArray<Object> old = this.tessellate$scales;
        int length = Math.min(PehkuiScaleIndex.MOST, PehkuiScaleIndex.NEXT.get());
        AtomicReferenceArray<Object> longer = new AtomicReferenceArray<>(length);
        for (int i = 0; old != null && i < old.length(); i++) {
            longer.setPlain(i, old.getPlain(i));
        }
        this.tessellate$scales = longer;
        return longer;
    }
}
