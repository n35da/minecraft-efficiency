package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.LandInTheMaking;

@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorMixin {

    @WrapMethod(method = "applyBiomeDecoration")
    private void tessellate$makingLand(WorldGenLevel level, ChunkAccess chunk,
            StructureManager structures, Operation<Void> original) {
        LandInTheMaking.during(level, () -> original.call(level, chunk, structures));
    }
}
