package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.LevelReader;
import org.spongepowered.asm.mixin.Mixin;

import java.util.function.BooleanSupplier;

// The village-distance tracker inside the point-of-interest manager is a single priority
// queue per level. Iron golems on two region workers both asked how far they were from a
// village (ServerLevel.isVillage) and corrupted it on the PC. Every use of the tracker, and of
// the manager's own loaded-chunk set, takes the same monitor as SectionStorageMixin.
@Mixin(PoiManager.class)
public abstract class PoiManagerMixin {
    @WrapMethod(method = "sectionsToVillage")
    private int tessellate$lockedSectionsToVillage(SectionPos sectionPos,
                                                   Operation<Integer> original) {
        synchronized (this) {
            return original.call(sectionPos);
        }
    }

    @WrapMethod(method = "tick")
    private void tessellate$lockedTick(BooleanSupplier haveTime, Operation<Void> original) {
        synchronized (this) {
            original.call(haveTime);
        }
    }

    @WrapMethod(method = "setDirty")
    private void tessellate$lockedSetDirty(long sectionPos, Operation<Void> original) {
        synchronized (this) {
            original.call(sectionPos);
        }
    }

    @WrapMethod(method = "onSectionLoad")
    private void tessellate$lockedOnSectionLoad(long sectionPos, Operation<Void> original) {
        synchronized (this) {
            original.call(sectionPos);
        }
    }

    @WrapMethod(method = "ensureLoadedAndValid")
    private void tessellate$lockedEnsureLoaded(LevelReader reader, BlockPos center, int radius,
                                               Operation<Void> original) {
        synchronized (this) {
            original.call(reader, center, radius);
        }
    }
}
