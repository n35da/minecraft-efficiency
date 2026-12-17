package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomSequences;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.RegionWorkers;

// Loot tables with a random sequence (every block's drops, for one) look their sequence up in
// one server-wide map, adding it on first use. Two regions breaking blocks at once wrote that
// map together and corrupted it (PC spread run: ArrayIndexOutOfBoundsException in its rehash,
// from water washing away a block on a worker).
//
// The map is now only touched under the RandomSequences lock. A worker also does not keep the
// shared sequence: it draws one seed from it under the lock and gets its own random source,
// because a shared XoroshiroRandomSource advanced from two threads can lose its state. Parallel
// regions already make the order of loot rolls differ from vanilla, so per-world loot sequences
// are not reproducible while regions tick in parallel either way.
@Mixin(RandomSequences.class)
public abstract class RandomSequencesMixin {

    @WrapMethod(method = "get(Lnet/minecraft/resources/Identifier;J)Lnet/minecraft/util/RandomSource;")
    private RandomSource tessellate$threadSafeGet(Identifier key, long worldSeed,
                                                  Operation<RandomSource> original) {
        if (!RegionWorkers.isWorkerThread()) {
            synchronized (this) {
                return original.call(key, worldSeed);
            }
        }
        long seed;
        synchronized (this) {
            seed = original.call(key, worldSeed).nextLong();
        }
        return new XoroshiroRandomSource(seed);
    }
}
