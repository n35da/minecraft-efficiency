package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Optional;
import java.util.function.BooleanSupplier;

// Section storage (points of interest: beds, job sites, bells) is one hash map per level that
// region workers read and fill in at the same time, for example villagers and golems looking
// for a village. Every access to the map and its dirty set takes this storage's monitor.
// The lock is reentrant, held only for a lookup or a save pass, and never across the region
// barrier, so it cannot deadlock with the main thread.
@Mixin(SectionStorage.class)
public abstract class SectionStorageMixin {
    @WrapMethod(method = "get")
    private Optional<?> tessellate$lockedGet(long sectionPos, Operation<Optional<?>> original) {
        synchronized (this) {
            return original.call(sectionPos);
        }
    }

    @WrapMethod(method = "getOrLoad")
    private Optional<?> tessellate$lockedGetOrLoad(long sectionPos,
                                                   Operation<Optional<?>> original) {
        synchronized (this) {
            return original.call(sectionPos);
        }
    }

    @WrapMethod(method = "getOrCreate")
    private Object tessellate$lockedGetOrCreate(long sectionPos, Operation<Object> original) {
        synchronized (this) {
            return original.call(sectionPos);
        }
    }

    @WrapMethod(method = "setDirty")
    private void tessellate$lockedSetDirty(long sectionPos, Operation<Void> original) {
        synchronized (this) {
            original.call(sectionPos);
        }
    }

    @WrapMethod(method = "tick")
    private void tessellate$lockedTick(BooleanSupplier haveTime, Operation<Void> original) {
        synchronized (this) {
            original.call(haveTime);
        }
    }

    @WrapMethod(method = "flushAll")
    private void tessellate$lockedFlushAll(Operation<Void> original) {
        synchronized (this) {
            original.call();
        }
    }

    @WrapMethod(method = "flush")
    private void tessellate$lockedFlush(ChunkPos chunkPos, Operation<Void> original) {
        synchronized (this) {
            original.call(chunkPos);
        }
    }

    @WrapMethod(method = "hasWork")
    private boolean tessellate$lockedHasWork(Operation<Boolean> original) {
        synchronized (this) {
            return original.call();
        }
    }
}
