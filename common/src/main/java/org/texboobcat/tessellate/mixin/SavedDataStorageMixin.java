package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.spongepowered.asm.mixin.Mixin;

// Saved data (raids, map data, mod data) is looked up through a plain HashMap cache. Region
// workers can ask for it at the same time, for example two workers loading map data, so the
// lookups take the storage's lock. Each call is short; the lock is not held while the data is
// used.
@Mixin(SavedDataStorage.class)
public abstract class SavedDataStorageMixin {

    @WrapMethod(method = "get")
    private SavedData tessellate$lockedGet(SavedDataType<?> type, Operation<SavedData> original) {
        synchronized (this) {
            return original.call(type);
        }
    }

    @WrapMethod(method = "computeIfAbsent")
    private SavedData tessellate$lockedComputeIfAbsent(SavedDataType<?> type,
                                                       Operation<SavedData> original) {
        synchronized (this) {
            return original.call(type);
        }
    }

    @WrapMethod(method = "set")
    private void tessellate$lockedSet(SavedDataType<?> type, SavedData data,
                                      Operation<Void> original) {
        synchronized (this) {
            original.call(type, data);
        }
    }
}
