package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import org.spongepowered.asm.mixin.Mixin;

// Saved data (raids, map data, mod data) is looked up through a plain HashMap cache. Region
// workers can ask for it at the same time, for example two workers loading map data, so the
// lookups take the storage's lock. Each call is short; the lock is not held while the data is
// used.
@Mixin(DimensionDataStorage.class)
public abstract class DimensionDataStorageMixin {

    @WrapMethod(method = "get")
    private SavedData tessellate$lockedGet(Function<CompoundTag, SavedData> load, String name,
                                           Operation<SavedData> original) {
        synchronized (this) {
            return original.call(load, name);
        }
    }

    @WrapMethod(method = "computeIfAbsent")
    private SavedData tessellate$lockedComputeIfAbsent(Function<CompoundTag, SavedData> load,
            Supplier<SavedData> create, String name, Operation<SavedData> original) {
        synchronized (this) {
            return original.call(load, create, name);
        }
    }

    @WrapMethod(method = "set")
    private void tessellate$lockedSet(String name, SavedData data, Operation<Void> original) {
        synchronized (this) {
            original.call(name, data);
        }
    }
}
