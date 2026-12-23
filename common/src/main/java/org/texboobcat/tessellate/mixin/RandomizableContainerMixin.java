package org.texboobcat.tessellate.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.EntityMainThreadRetry;

// Vanilla clears a container's loot table before it fills the container. If the fill then needs
// the main thread (an explorer map looking for a structure in ungenerated land), a rerun would
// find no loot table and leave the chest empty for good. Inside a tick on a worker, an unopened
// container is opened on the main thread instead, before anything changes. Each container is
// opened once, so this costs nothing measurable.
@Mixin(RandomizableContainer.class)
public interface RandomizableContainerMixin {

    @Inject(method = "unpackLootTable", at = @At("HEAD"))
    private void tessellate$unpackOnMainThread(Player player, CallbackInfo ci) {
        RandomizableContainer self = (RandomizableContainer) this;
        if (self.getLootTable() != null && EntityMainThreadRetry.handles()) {
            BlockPos pos = self.getBlockPos();
            throw EntityMainThreadRetry.mainThreadOnly(pos.getX() >> 4, pos.getZ() >> 4,
                "a loot fill,");
        }
    }
}
