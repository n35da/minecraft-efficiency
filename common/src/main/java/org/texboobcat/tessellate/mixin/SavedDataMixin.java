package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.io.File;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.saveddata.SavedData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.WholeFiles;

// 1.20.1 writes saved data over the old file. A server killed at that moment leaves half a file,
// which the next start can't read: once that emptied every Sophisticated Backpack of a test world,
// without Tessellate. Written beside the old file first, either the old or the new one is whole.
@Mixin(SavedData.class)
public abstract class SavedDataMixin {

    @WrapOperation(method = "save(Ljava/io/File;)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/CompoundTag;"
            + "Ljava/io/File;)V"))
    private void tessellate$writeBeside(CompoundTag tag, File file, Operation<Void> original) {
        WholeFiles.write(file, beside -> original.call(tag, beside));
    }
}
