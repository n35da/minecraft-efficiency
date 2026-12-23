package org.texboobcat.tessellate.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

// RebornCore (TechReborn) keeps one static map of chunk listeners for every level: multiblock
// machines add and remove themselves from their ticks, and a mixin reads it on every block
// change, so region workers read and change it at once (review-mt22 part 4, S2). Ticking the
// machines on the main thread does not help, because the reads come from block changes anywhere.
// A read-write lock keeps the reads cheap; get hands out a copy, because callers iterate the set
// while another worker may add to it. Skipped when RebornCore is not installed.
@Pseudo
@Mixin(targets = "reborncore.common.misc.world.ChunkPosMultiMap")
public abstract class RebornChunkListenersLockMixin {

    @Unique
    private final ReentrantReadWriteLock tessellate$lock = new ReentrantReadWriteLock();

    @WrapMethod(method = "add", require = 0)
    private void tessellate$lockAdd(Level level, ChunkPos pos, Object value,
                                    Operation<Void> original) {
        this.tessellate$lock.writeLock().lock();
        try {
            original.call(level, pos, value);
        } finally {
            this.tessellate$lock.writeLock().unlock();
        }
    }

    @WrapMethod(method = "remove", require = 0)
    private void tessellate$lockRemove(Level level, ChunkPos pos, Object value,
                                       Operation<Void> original) {
        this.tessellate$lock.writeLock().lock();
        try {
            original.call(level, pos, value);
        } finally {
            this.tessellate$lock.writeLock().unlock();
        }
    }

    @WrapMethod(method = "get", require = 0)
    private Set<Object> tessellate$lockGet(Level level, ChunkPos pos,
                                           Operation<Set<Object>> original) {
        this.tessellate$lock.readLock().lock();
        try {
            Set<Object> listeners = original.call(level, pos);
            return listeners == null || listeners.isEmpty() ? listeners : new HashSet<>(listeners);
        } finally {
            this.tessellate$lock.readLock().unlock();
        }
    }
}
