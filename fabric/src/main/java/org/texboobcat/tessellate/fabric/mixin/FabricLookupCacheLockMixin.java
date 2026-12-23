package org.texboobcat.tessellate.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.fabricmc.fabric.impl.lookup.block.BlockApiCacheImpl;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// Fabric API's lookup module keeps a plain map of lists of caches on each level, which
// BlockApiCache.create adds to and block entity load and unload clear. Mods create those caches
// lazily from block entity ticks (TechReborn's cables do), so two region workers could change the
// map at once (review-mt22 R2). Both methods are short; one lock per level serializes them.
// Applied after Fabric API's own mixin (priority), and skipped if that mixin is absent.
@Mixin(value = ServerLevel.class, priority = 1500)
public abstract class FabricLookupCacheLockMixin {

    @Unique
    private final Object tessellate$lookupCacheLock = new Object();

    @WrapMethod(method = "fabric_registerCache", require = 0)
    private void tessellate$lockRegister(BlockPos pos, BlockApiCacheImpl<?, ?> cache,
                                         Operation<Void> original) {
        synchronized (this.tessellate$lookupCacheLock) {
            original.call(pos, cache);
        }
    }

    @WrapMethod(method = "fabric_invalidateCache", require = 0)
    private void tessellate$lockInvalidate(BlockPos pos, Operation<Void> original) {
        synchronized (this.tessellate$lookupCacheLock) {
            original.call(pos);
        }
    }
}
