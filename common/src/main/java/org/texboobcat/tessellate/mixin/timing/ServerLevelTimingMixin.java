package org.texboobcat.tessellate.mixin.timing;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PhaseStats;

// Times vanilla's entity-section bookkeeping (loading and unloading entities with their chunks)
// on the main thread. Timing only; see MinecraftServerTimingMixin.
@Mixin(ServerLevel.class)
public abstract class ServerLevelTimingMixin {

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/entity/PersistentEntitySectionManager;tick()V"),
        require = 0)
    private void tessellate$timeEntitySections(PersistentEntitySectionManager<?> manager,
            Operation<Void> original) {
        PhaseStats.measure(PhaseStats.Phase.ENTITY_SECTIONS, () -> original.call(manager));
    }
}
