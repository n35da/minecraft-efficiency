package org.texboobcat.tessellate.compat;

import org.texboobcat.tessellate.api.TessellateApiInternal;

// Create add-ons (Steam 'n' Rails, Copycats, Slice & Dice and many more) build their machines on
// Create's own classes and join the same networks, whatever their mod id is. While "create:*" is
// kept on the main thread, so is everything built on those classes.
public final class CreateClasses {

    private static final Class<?> BLOCK_ENTITY =
        find("com.simibubi.create.foundation.blockEntity.SmartBlockEntity");
    private static final Class<?> BLOCK = find("com.simibubi.create.foundation.block.IBE");
    private static final ClassValue<Boolean> OWNED = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return BLOCK_ENTITY != null && BLOCK_ENTITY.isAssignableFrom(type)
                || BLOCK != null && BLOCK.isAssignableFrom(type);
        }
    };

    private CreateClasses() {
    }

    // Whether a block entity or block is built on Create's classes and Create is kept on main.
    public static boolean onMainThread(Object machine) {
        return BLOCK_ENTITY != null && OWNED.get(machine.getClass())
            && TessellateApiInternal.namesWholeModBlocks("create");
    }

    private static Class<?> find(String name) {
        try {
            return Class.forName(name, false, CreateClasses.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError absent) {
            return null;
        }
    }
}
