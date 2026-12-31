package org.texboobcat.tessellate.api;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionTracker;

import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Compatibility hooks for mods whose entity ticks are not worker-thread safe. */
public final class TessellateApi {

    private static final Set<EntityType<?>> MAIN_THREAD_ENTITY_TYPES =
        ConcurrentHashMap.newKeySet();
    private static final Set<BlockEntityType<?>> MAIN_THREAD_BLOCK_ENTITY_TYPES =
        ConcurrentHashMap.newKeySet();
    private static volatile ConfiguredEntities configuredEntities =
        parseConfiguredEntities(Set.of());
    private static volatile ConfiguredEntities remoteEntities =
        parseConfiguredEntities(Set.of());
    private static volatile ConfiguredBlockEntities remoteBlockEntities =
        configuredBlockEntities(Set.of());
    private static volatile ConfiguredBlockEntities configuredBlockEntities =
        configuredBlockEntities(Set.of());

    private record ConfiguredEntities(Set<ResourceLocation> ids, Set<String> namespaces,
                                      ConcurrentMap<EntityType<?>, Boolean> decisions) {

        boolean names(EntityType<?> type) {
            return this.decisions.computeIfAbsent(type, candidate -> {
                ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(candidate);
                return this.ids.contains(key) || this.namespaces.contains(key.getNamespace());
            });
        }
    }

    private record ConfiguredBlockEntities(Set<ResourceLocation> ids,
                                           ConcurrentMap<BlockEntityType<?>, Boolean> decisions) {
    }

    private TessellateApi() {
    }

    /**
     * Makes every entity of {@code type} tick on the server's main thread.
     * Call this once during mod initialization. Repeated registrations are harmless.
     */
    public static void registerMainThreadEntity(EntityType<?> type) {
        MAIN_THREAD_ENTITY_TYPES.add(Objects.requireNonNull(type, "type"));
    }

    /**
     * Makes every block entity of {@code type} tick on the server's main thread.
     * This is a compatibility fallback; prefer dispatching only the unsafe operation.
     */
    public static void registerMainThreadBlockEntity(BlockEntityType<?> type) {
        MAIN_THREAD_BLOCK_ENTITY_TYPES.add(Objects.requireNonNull(type, "type"));
    }

    public static boolean requiresMainThreadEntityTick(EntityType<?> type) {
        Objects.requireNonNull(type, "type");
        if (MAIN_THREAD_ENTITY_TYPES.contains(type)) {
            return true;
        }
        return configuredEntities.names(type) || remoteEntities.names(type);
    }

    static void configureMainThreadEntities(Collection<String> entityIds) {
        configuredEntities = parseConfiguredEntities(entityIds);
    }

    static void configureRemoteMainThreadEntities(Collection<String> entityIds) {
        remoteEntities = parseConfiguredEntities(entityIds);
    }

    static void configureRemoteMainThreadBlockEntities(Collection<String> blockEntityIds) {
        remoteBlockEntities = configuredBlockEntities(parseIds(blockEntityIds));
    }

    static void configureMainThreadBlockEntities(Collection<String> blockEntityIds) {
        configuredBlockEntities = configuredBlockEntities(parseIds(blockEntityIds));
        configuredBlockEntityNamespaces = parseNamespaces(blockEntityIds);
        MAIN_THREAD_BLOCKS.clear();
    }

    // The mods named whole, as "modid:*".
    private static Set<String> parseNamespaces(Collection<String> ids) {
        return ids.stream()
            .filter(Objects::nonNull)
            .map(String::strip)
            .filter(id -> id.endsWith(":*"))
            .map(id -> id.substring(0, id.length() - 2))
            .filter(ns -> ResourceLocation.tryParse(ns + ":x") != null)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    // Scheduled ticks of a mod named whole ("modid:*") run on the main thread as well: a rail or a
    // contact without a block entity changes the same shared networks.
    private static final ConcurrentMap<net.minecraft.world.level.block.Block, Boolean>
        MAIN_THREAD_BLOCKS = new ConcurrentHashMap<>();

    static boolean requiresMainThreadBlockTick(net.minecraft.world.level.block.Block block) {
        Set<String> namespaces = configuredBlockEntityNamespaces;
        return !namespaces.isEmpty() && MAIN_THREAD_BLOCKS.computeIfAbsent(block, candidate ->
            namespaces.contains(BuiltInRegistries.BLOCK.getKey(candidate).getNamespace()));
    }

    // "modid:*" in mainThreadBlockEntities: every block entity type of that mod.
    private static volatile Set<String> configuredBlockEntityNamespaces = Set.of();

    static Set<String> configuredBlockEntityNamespaces() {
        return configuredBlockEntityNamespaces;
    }

    // Configured block-entity ids that no registered type has, for a startup warning.
    static java.util.List<String> unregisteredConfiguredBlockEntities() {
        return configuredBlockEntities.ids().stream()
            .filter(id -> !BuiltInRegistries.BLOCK_ENTITY_TYPE.containsKey(id))
            .map(ResourceLocation::toString)
            .sorted()
            .toList();
    }

    private static Set<ResourceLocation> parseIds(Collection<String> ids) {
        Objects.requireNonNull(ids, "ids");
        return ids.stream()
            .filter(Objects::nonNull)
            .map(ResourceLocation::tryParse)
            .filter(Objects::nonNull)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private static ConfiguredEntities parseConfiguredEntities(Collection<String> entityIds) {
        Objects.requireNonNull(entityIds, "entityIds");
        Set<ResourceLocation> ids = entityIds.stream()
            .filter(Objects::nonNull)
            .map(ResourceLocation::tryParse)
            .filter(Objects::nonNull)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new ConfiguredEntities(ids, parseNamespaces(entityIds), new ConcurrentHashMap<>());
    }

    public static boolean requiresMainThreadBlockEntityTick(BlockEntityType<?> type) {
        Objects.requireNonNull(type, "type");
        if (MAIN_THREAD_BLOCK_ENTITY_TYPES.contains(type)) {
            return true;
        }
        ConfiguredBlockEntities configured = configuredBlockEntities;
        Set<String> namespaces = configuredBlockEntityNamespaces;
        if (configured.decisions().computeIfAbsent(type, candidate -> {
            ResourceLocation key = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(candidate);
            return key != null && (configured.ids().contains(key)
                || namespaces.contains(key.getNamespace()));
        })) {
            return true;
        }
        ConfiguredBlockEntities remote = remoteBlockEntities;
        return remote.decisions().computeIfAbsent(type, candidate ->
            remote.ids().contains(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(candidate)));
    }

    public static boolean hasMainThreadBlockEntityTypes() {
        return !MAIN_THREAD_BLOCK_ENTITY_TYPES.isEmpty() || !remoteBlockEntities.ids().isEmpty()
            || !configuredBlockEntities.ids().isEmpty() || !configuredBlockEntityNamespaces.isEmpty();
    }

    /** Returns whether the current call is executing inside a Tessellate region scope. */
    public static boolean isRegionThread() {
        return RegionThreadContext.currentBinding() != null;
    }

    /** Returns whether the current region scope owns {@code pos} in {@code level}. */
    public static boolean ownsCurrentRegion(ServerLevel level, BlockPos pos) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(pos, "pos");
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        return binding != null
            && binding.levelKey().equals(level.dimension().location().toString())
            && binding.region().ownsChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** Fails when code attempts a positional operation outside its owning region scope. */
    public static void requireCurrentRegion(ServerLevel level, BlockPos pos) {
        if (!ownsCurrentRegion(level, pos)) {
            throw new IllegalStateException("current region does not own " + pos + " in "
                + level.dimension().location());
        }
    }

    /**
     * Runs {@code work} in the region currently owning {@code pos}. Owner-local calls run inline;
     * all other calls are queued and return immediately. Queued work runs during that region's
     * next tick, so work queued in the server's last tick before it stops is not run; use
     * {@link #executeOnMainThread(Runnable)} for work that must survive a shutdown.
     */
    public static void executeOnRegion(ServerLevel level, BlockPos pos, Runnable work) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(work, "work");
        if (ownsCurrentRegion(level, pos)) {
            work.run();
            return;
        }
        LevelRegionIndex index = RegionTracker.index(level);
        if (index == null) {
            executeOnMainThread(work);
        } else {
            index.enqueueRegionWork(pos.immutable(), work);
        }
    }

    private static ConfiguredBlockEntities configuredBlockEntities(Set<ResourceLocation> ids) {
        return new ConfiguredBlockEntities(ids, new ConcurrentHashMap<>());
    }

    /**
     * Queues {@code work} for the server's main thread. This method always returns before the work
     * runs, so callers must not depend on its result.
     */
    public static void executeOnMainThread(Runnable work) {
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
            Objects.requireNonNull(work, "work"));
    }

    /**
     * Queues main-thread work and leases the region owning {@code target} before it runs.
     */
    public static void executeOnMainThread(ServerLevel level, BlockPos target, Runnable work) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(work, "work");
        executeOnMainThread(() -> {
            LevelRegionIndex index = RegionTracker.index(level);
            if (index != null) {
                index.leaseChunk(net.minecraft.world.level.ChunkPos.asLong(
                    target.getX() >> 4, target.getZ() >> 4));
            }
            work.run();
        });
    }
}
