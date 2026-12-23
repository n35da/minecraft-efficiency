package org.texboobcat.tessellate.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongList;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

// WorldWeaver keeps disco lamp claims in one static WeakHashMap of plain per-level hash maps,
// reached from the controller's tick and from the lamps' neighbour updates and block ticks, so two
// regions can change it at once (review-mt22 part 4, S4). One lock covers every method that
// changes those maps, and both reads in claimOf (whose return type is WorldWeaver's own, so the
// two map reads are wrapped instead of the method). isDriven, refresh, lampPlaced and
// controllerRemoved only call these. Added by TessellateMixinPlugin only when WorldWeaver is
// installed.
@Pseudo
@Mixin(targets = "de.ambertation.wover.block.api.redstone.DiscoNetworks")
public abstract class WorldWeaverDiscoNetworksLockMixin {

    @Unique
    private static final ReentrantLock TESSELLATE$LOCK = new ReentrantLock();

    @WrapMethod(method = "claim(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;I)Z",
        require = 0)
    private static boolean tessellate$lockedClaim(ServerLevel level, BlockPos lamp,
            BlockPos controller, int distance, Operation<Boolean> original) {
        TESSELLATE$LOCK.lock();
        try {
            return original.call(level, lamp, controller, distance);
        } finally {
            TESSELLATE$LOCK.unlock();
        }
    }

    @WrapMethod(method = "release(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Ljava/util/function/LongPredicate;)Lit/unimi/dsi/fastutil/longs/LongList;",
        require = 0)
    private static LongList tessellate$lockedRelease(ServerLevel level, BlockPos controller,
            LongPredicate filter, Operation<LongList> original) {
        TESSELLATE$LOCK.lock();
        try {
            return original.call(level, controller, filter);
        } finally {
            TESSELLATE$LOCK.unlock();
        }
    }

    @WrapMethod(method = "lampRemoved(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)V",
        require = 0)
    private static void tessellate$lockedLampRemoved(ServerLevel level, BlockPos pos,
            Operation<Void> original) {
        TESSELLATE$LOCK.lock();
        try {
            original.call(level, pos);
        } finally {
            TESSELLATE$LOCK.unlock();
        }
    }

    @WrapOperation(method = "claimOf", require = 0, at = @At(value = "INVOKE",
        target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"))
    private static Object tessellate$lockedLevelClaims(Map<?, ?> claims, Object level,
            Operation<Object> original) {
        TESSELLATE$LOCK.lock();
        try {
            return original.call(claims, level);
        } finally {
            TESSELLATE$LOCK.unlock();
        }
    }

    @WrapOperation(method = "claimOf", require = 0, at = @At(value = "INVOKE",
        target = "Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;get(J)Ljava/lang/Object;"))
    private static Object tessellate$lockedClaimAt(Long2ObjectMap<?> claims, long pos,
            Operation<Object> original) {
        TESSELLATE$LOCK.lock();
        try {
            return original.call(claims, pos);
        } finally {
            TESSELLATE$LOCK.unlock();
        }
    }
}
