package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.npc.villager.VillagerType;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// Lithostitched fills a plain static cache inside VillagerType.byBiome (HashMap.computeIfAbsent),
// so two villagers created at once in two regions can meet there while it fills (review-mt22
// part 4, S5). One lock around byBiome covers any mod that does the same; the call is cheap and
// rare (once per villager created).
@Mixin(VillagerType.class)
public abstract class VillagerTypeByBiomeMixin {

    @Unique
    private static final Object TESSELLATE$BY_BIOME_LOCK = new Object();

    @WrapMethod(method = "byBiome")
    private static ResourceKey<VillagerType> tessellate$lockByBiome(Holder<Biome> biome,
            Operation<ResourceKey<VillagerType>> original) {
        synchronized (TESSELLATE$BY_BIOME_LOCK) {
            return original.call(biome);
        }
    }
}
