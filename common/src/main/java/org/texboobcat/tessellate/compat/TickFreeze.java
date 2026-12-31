package org.texboobcat.tessellate.compat;

import com.mojang.logging.LogUtils;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;

// Minecraft 1.20.1 has no /tick command; Carpet adds one, with a freeze that later versions
// brought into the game. Carpet stops vanilla's chunk ticking by changing calls this mod replaces,
// so the mod asks Carpet itself. Without Carpet a level always runs normally.
public final class TickFreeze {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Class<?> LEVEL_INTERFACE = find("carpet.fakes.LevelInterface");
    private static final MethodHandle MANAGER = method(LEVEL_INTERFACE, "tickRateManager");
    private static final MethodHandle RUNS =
        method(MANAGER == null ? null : MANAGER.type().returnType(), "runsNormally");

    private TickFreeze() {
    }

    public static boolean runsNormally(ServerLevel level) {
        if (RUNS == null || !LEVEL_INTERFACE.isInstance(level)) {
            return true;
        }
        try {
            return (boolean) RUNS.invoke(MANAGER.invoke(level));
        } catch (Throwable failure) {
            throw new IllegalStateException("Carpet's tick rate could not be read", failure);
        }
    }

    private static Class<?> find(String name) {
        try {
            return Class.forName(name, false, TickFreeze.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError absent) {
            return null;
        }
    }

    private static MethodHandle method(Class<?> owner, String name) {
        if (owner == null) {
            return null;
        }
        try {
            Method method = owner.getMethod(name);
            return MethodHandles.publicLookup().unreflect(method);
        } catch (ReflectiveOperationException changed) {
            LOGGER.warn("tessellate: this Carpet version has no {}.{}, so /tick freeze does not stop "
                + "chunk ticking", owner.getName(), name);
            return null;
        }
    }
}
