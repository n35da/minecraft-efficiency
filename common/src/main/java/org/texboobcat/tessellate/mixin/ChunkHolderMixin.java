package org.texboobcat.tessellate.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.LevelRegionIndex;

// Remembers which chunk holders recorded a block or light change, so the regional broadcast
// visits those only. ChunkMap hands every holder its ServerLevel as the height accessor.
@Mixin(ChunkHolder.class)
public abstract class ChunkHolderMixin {

    @Shadow
    @Final
    private LevelHeightAccessor levelHeightAccessor;

    @Inject(method = {"blockChanged", "sectionLightChanged"}, at = @At("RETURN"))
    private void tessellate$rememberChange(CallbackInfo ci) {
        if (this.levelHeightAccessor instanceof ServerLevel level && (Object) level.getChunkSource()
                instanceof LevelRegionIndex.RegionalChunkAccess chunks) {
            chunks.tessellate$holderChanged((ChunkHolder) (Object) this);
        }
    }
}
