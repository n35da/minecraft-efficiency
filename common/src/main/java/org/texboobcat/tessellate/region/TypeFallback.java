package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.Ownership;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Per-type fallback: one unsafe type moves to the main-thread phase, the rest stay parallel.
//
// Upstream Tessellate answers any worker failure by turning parallel ticking off for the whole
// session. That is safe but throws away the speedup because of one mod's mob. Here a failure that
// can be pinned on an entity or block-entity type demotes only that type: from then on every tick
// of it is handed to the main thread, which runs it after all regions have finished, exactly where
// mod-registered main-thread types already run.
//
// In the default wait-for-all-regions mode no pause is needed to make the switch safe. The set
// is concurrent, so a worker that reaches another entity of the type later in the same tick
// already defers it, and the main thread does not run until every region has finished.
//
// Demotions last for the session. The log line names the type so it can be added to
// compatibility.mainThreadEntities to keep it on the main thread after a restart.
public final class TypeFallback {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final Set<EntityType<?>> ENTITIES = ConcurrentHashMap.newKeySet();
    private static final Set<BlockEntityType<?>> BLOCK_ENTITIES = ConcurrentHashMap.newKeySet();
    private static final Map<String, String> REASONS = new ConcurrentHashMap<>();

    private TypeFallback() {
    }

    // Wires the ownership audit to name and demote what it catches.
    public static void installAuditHooks() {
        Ownership.installSubjectHooks(new Ownership.SubjectHooks() {
            @Override
            public String describe(Object subject) {
                return TypeFallback.describe(subject);
            }

            @Override
            public void demote(Object subject, String reason) {
                demoteSubject(subject, reason, null);
            }
        });
    }

    public static boolean isDemoted(EntityType<?> type) {
        return !ENTITIES.isEmpty() && ENTITIES.contains(type);
    }

    public static boolean isDemoted(BlockEntityType<?> type) {
        return !BLOCK_ENTITIES.isEmpty() && BLOCK_ENTITIES.contains(type);
    }

    // Demotes the type a worker is ticking. Returns true if the type is now on the main thread,
    // which tells the caller the failure has been handled and must not end parallel ticking.
    public static boolean demoteSubject(Object subject, String reason, Throwable failure) {
        if (!Config.perTypeFallback) {
            return false;
        }
        if (subject instanceof EntityType<?> type) {
            if (ENTITIES.add(type)) {
                announce("entity", describe(type), reason, failure);
            }
            return true;
        }
        if (subject instanceof BlockEntityType<?> type) {
            if (BLOCK_ENTITIES.add(type)) {
                announce("block entity", describe(type), reason, failure);
            }
            return true;
        }
        return false;
    }

    static String describe(Object subject) {
        if (subject instanceof EntityType<?> type) {
            return String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(type));
        }
        if (subject instanceof BlockEntityType<?> type) {
            return String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type));
        }
        return String.valueOf(subject);
    }

    private static void announce(String kind, String id, String reason, Throwable failure) {
        REASONS.put(id, reason);
        String keep = "entity".equals(kind)
            ? " Add it to compatibility.mainThreadEntities to keep it there after a restart."
            : "";
        if (failure == null) {
            LOGGER.warn("tessellate: moved {} type {} to the main-thread phase for this session "
                + "({}). Other types keep ticking in parallel.{}", kind, id, reason, keep);
        } else {
            LOGGER.warn("tessellate: moved {} type {} to the main-thread phase for this session "
                + "after it failed on a region worker ({}). Other types keep ticking in "
                + "parallel.{}", kind, id, reason, keep, failure);
        }
    }

    // Lines for /tessellate demoted.
    public static List<String> describeAll() {
        List<String> lines = new ArrayList<>();
        for (EntityType<?> type : ENTITIES) {
            String id = describe(type);
            lines.add("entity " + id + ": " + REASONS.getOrDefault(id, "unknown"));
        }
        for (BlockEntityType<?> type : BLOCK_ENTITIES) {
            String id = describe(type);
            lines.add("block entity " + id + ": " + REASONS.getOrDefault(id, "unknown"));
        }
        lines.sort(String::compareTo);
        return lines;
    }

    public static int count() {
        return ENTITIES.size() + BLOCK_ENTITIES.size();
    }

    public static void reset() {
        ENTITIES.clear();
        BLOCK_ENTITIES.clear();
        REASONS.clear();
    }
}
