package org.texboobcat.tessellate.region;

import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.entity.EntityTypeTest;

// Every entity whose type is in the tag, for a selector such as @e[type=#skeletons]. Vanilla
// searches those among all entities. EntityLookupMixin walks only the types that are in the tag.
public record TypesInTag(TagKey<EntityType<?>> tag) implements EntityTypeTest<Entity, Entity> {

    public boolean holds(Object type) {
        return type instanceof EntityType<?> known && known.is(this.tag);
    }

    @Override
    public Entity tryCast(Entity entity) {
        return entity.getType().is(this.tag) ? entity : null;
    }

    @Override
    public Class<? extends Entity> getBaseClass() {
        return Entity.class;
    }
}
