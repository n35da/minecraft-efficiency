package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.EntityTypeTest;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.ConcurrentInt2ObjectMap;
import org.texboobcat.tessellate.region.TypesInTag;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;

// Makes the level's entity id and UUID indexes safe to write from more than one thread.
//
// Sharding by cell fixes the spatial containers, but these two are not spatially keyed and stay
// level-wide. They are written whenever an entity is added or removed, which entity ticking itself
// causes through events such as mob deaths, item spawns, and fired arrows. Two region workers
// would write the same map with nothing between them.
//
// chunkVisibility is deliberately not converted. It is written only by chunk status
// changes on the main thread, so it is made safe by keeping chunk processing out of the parallel
// window rather than paying for a concurrent container on every section creation.
@Mixin(EntityLookup.class)
public abstract class EntityLookupMixin<T extends EntityAccess> {

    private static final org.slf4j.Logger TESSELLATE_LOGGER =
        com.mojang.logging.LogUtils.getLogger();

    @Shadow
    @Final
    @Mutable
    private Int2ObjectMap<T> byId;

    @Shadow
    @Final
    @Mutable
    private Map<UUID, T> byUuid;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$makeIndexesConcurrent(CallbackInfo ci) {
        if (!Config.shardEntityStorage) {
            return;
        }
        this.byId = new ConcurrentInt2ObjectMap<>();
        this.byUuid = new ConcurrentHashMap<>();
        // Logged because a swap that silently did not happen looks exactly like one that did,
        // right up until two workers corrupt the index.
        TESSELLATE_LOGGER.info("tessellate: entity id/uuid indexes made concurrent");
    }

    // A search for one entity type, such as a datapack's @e[type=blaze,tag=x], or for the types in
    // a tag, walks only the entities of those types, in the same order. Vanilla walks every entity of the level and asks
    // each for its type.
    @WrapOperation(
        method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;"
            + "Lnet/minecraft/util/AbortableIterationConsumer;)V",
        at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/ints/Int2ObjectMap;values()"
            + "Lit/unimi/dsi/fastutil/objects/ObjectCollection;", remap = false))
    private ObjectCollection<T> tessellate$walkOneType(Int2ObjectMap<T> map,
            Operation<ObjectCollection<T>> original,
            @Local(argsOnly = true) EntityTypeTest<T, ?> test) {
        if (test instanceof EntityType<?> && map instanceof ConcurrentInt2ObjectMap<T> indexed) {
            return indexed.valuesOf(test, EntityLookupMixin::tessellate$typeOf);
        }
        if ((Object) test instanceof TypesInTag types
                && map instanceof ConcurrentInt2ObjectMap<T> indexed) {
            return indexed.valuesOfGroups(types::holds, EntityLookupMixin::tessellate$typeOf);
        }
        return original.call(map);
    }

    @Unique
    @Nullable
    private static Object tessellate$typeOf(EntityAccess entity) {
        return entity instanceof Entity known ? known.getType() : null;
    }
}
