package org.texboobcat.tessellate.command;

import com.mojang.brigadier.CommandDispatcher;
import dev.architectury.networking.NetworkManager;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.joml.Vector3f;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.ViolationLog;
import org.texboobcat.tessellate.network.RegionVisualizationPayload;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.PhaseStats;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionSectionPos;
import org.texboobcat.tessellate.region.RegionTickState;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.SharedStateHandoff;
import org.texboobcat.tessellate.region.TypeFallback;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

// Inspection commands.
//
// /tessellate regions is the visible proof that partitioning matches the world; it is what
// the region benchmark checks before measuring anything.
public final class TessellateCommand {

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private static final int MAX_REGIONS_SHOWN = 8;
    private static final int MAX_VIOLATION_SITES_SHOWN = 10;
    private static final Set<UUID> VISUALIZERS = new HashSet<>();
    private static final DustParticleOptions CHUNK_PARTICLE = dust(1.0F, 1.0F, 1.0F);
    private static final DustParticleOptions IDLE_PARTICLE = dust(0.45F, 0.45F, 0.45F);
    private static final DustParticleOptions[] WORKER_PARTICLES = {
        dust(1.0F, 0.2F, 0.2F), dust(0.2F, 1.0F, 0.2F),
        dust(0.25F, 0.45F, 1.0F), dust(1.0F, 0.85F, 0.15F),
        dust(1.0F, 0.2F, 1.0F), dust(0.1F, 1.0F, 1.0F),
        dust(1.0F, 0.5F, 0.1F), dust(0.65F, 1.0F, 0.1F),
        dust(0.55F, 0.25F, 1.0F), dust(1.0F, 0.35F, 0.65F),
        dust(0.1F, 0.75F, 0.55F), dust(0.2F, 0.75F, 1.0F),
        dust(0.75F, 0.55F, 0.1F), dust(0.4F, 1.0F, 0.55F),
        dust(0.75F, 0.2F, 0.85F), dust(1.0F, 0.4F, 0.3F)
    };

    private TessellateCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("tessellate")
            .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
            .then(Commands.literal("regions")
                .executes(ctx -> regions(ctx.getSource(), false))
                .then(Commands.literal("verbose")
                    .executes(ctx -> regions(ctx.getSource(), true))))
            .then(Commands.literal("violations")
                .executes(ctx -> violations(ctx.getSource()))
                .then(Commands.literal("clear")
                    .executes(ctx -> clearViolations(ctx.getSource()))))
            .then(Commands.literal("demoted")
                .executes(ctx -> demoted(ctx.getSource())))
            .then(Commands.literal("parallel")
                .executes(ctx -> parallelStatus(ctx.getSource()))
                .then(Commands.literal("resume")
                    .executes(ctx -> parallelResume(ctx.getSource()))))
            .then(Commands.literal("phases")
                .executes(ctx -> phases(ctx.getSource())))
            .then(Commands.literal("visualize")
                .executes(ctx -> toggleVisualization(ctx.getSource()))
                .then(Commands.literal("on")
                    .executes(ctx -> setVisualization(ctx.getSource(), true)))
                .then(Commands.literal("off")
                    .executes(ctx -> setVisualization(ctx.getSource(), false)))));
    }

    private static int regions(CommandSourceStack source, boolean verbose) {
        if (!Config.regionsEnabled) {
            source.sendSuccess(() -> Component.literal("tessellate: region tracking is disabled"), false);
            return 0;
        }

        List<String> lines = new ArrayList<>();
        lines.add("execution: " + executionMode());
        sendStorageSummary(lines);
        sendDeferredSummary(lines);
        lines.add("autosave: " + RegionTracker.deferredAutosaves()
            + " busy-region attempt(s) deferred");

        int totalRegions = 0;
        for (LevelRegionIndex index : RegionTracker.indexes()) {
            totalRegions += sendIndexSummary(lines, index, verbose);
        }

        lines.add("total: " + totalRegions + " region(s)");
        lines.add("throttled region-ticks since start: " + RegionTracker.throttledRegionTicks());
        sendLines(source, lines);
        return totalRegions;
    }

    private static int parallelStatus(CommandSourceStack source) {
        String mode = executionMode();
        String spawning = org.texboobcat.tessellate.region.ParallelNaturalSpawner.parallelAllowed()
            ? "parallel" : "serial: "
                + org.texboobcat.tessellate.region.ParallelNaturalSpawner.degradeReason();
        source.sendSuccess(() -> Component.literal("tessellate: " + mode
            + "\nnatural spawning: " + spawning), false);
        return RegionTracker.parallelAllowed() ? 1 : 0;
    }

    private static int parallelResume(CommandSourceStack source) {
        boolean spawningWasSerial =
            !org.texboobcat.tessellate.region.ParallelNaturalSpawner.parallelAllowed();
        boolean spawning = org.texboobcat.tessellate.region.ParallelNaturalSpawner.resumeParallel();
        String refused = RegionTracker.resumeParallel();
        if (refused != null && RegionTracker.parallelAllowed() && spawningWasSerial && spawning) {
            source.sendSuccess(() -> Component.literal(
                "tessellate: parallel natural spawning resumed"), true);
            return 1;
        }
        String spawningNote = spawning ? "" : " Natural spawning stays serial: "
            + org.texboobcat.tessellate.region.ParallelNaturalSpawner.degradeReason() + ".";
        if (refused != null) {
            source.sendFailure(Component.literal("tessellate: " + refused + "." + spawningNote));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("tessellate: multithreaded ticking resumed. "
            + "If the same problem comes back, it will switch off again." + spawningNote), true);
        return 1;
    }

    // Main thread, at the start of a server tick: tell operators once that ticking switched to
    // single-threaded, and why.
    public static void notifyOperators(net.minecraft.server.MinecraftServer server) {
        String resumed = RegionTracker.onServerTick(server.getTickCount());
        if (resumed != null && !tellOperators(server, resumed)) {
            RegionTracker.keepSerialNotice(resumed);
        }
        for (String throttle = RegionTracker.takeThrottleNotice(); throttle != null;
             throttle = RegionTracker.takeThrottleNotice()) {
            // Also to the log: an admin reading it later, or a test, has no other record.
            LOGGER.info("{}", throttle);
            tellOperators(server, throttle);
        }
        String notice = RegionTracker.takeSerialNotice();
        if (notice == null) {
            return;
        }
        if (!tellOperators(server, notice)) {
            RegionTracker.keepSerialNotice(notice);
        }
    }

    // True if at least one operator was online to read it.
    private static boolean tellOperators(net.minecraft.server.MinecraftServer server,
                                         String notice) {
        java.util.function.Predicate<CommandSourceStack> operator =
            Commands.hasPermission(Commands.LEVEL_GAMEMASTERS);
        Component message = Component.literal("[Tessellate] " + notice)
            .withStyle(net.minecraft.ChatFormatting.GOLD);
        boolean told = false;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (operator.test(player.createCommandSourceStack())) {
                player.sendSystemMessage(message);
                told = true;
            }
        }
        return told;
    }

    private static String executionMode() {
        if (!Config.parallelTicking) {
            return "serial (regions.parallelTicking=false)";
        }
        if (!Config.parallelTickingConfigured()) {
            return "serial (shardEntityStorage and threadLocalRandom are required)";
        }
        if (!RegionTracker.parallelAllowed()) {
            return "serial - DEGRADED: " + RegionTracker.degradeReason();
        }
        if (!RegionWorkers.isRunning()) {
            return "serial (workers not running)";
        }
        return (Config.asyncRegionLoops ? "async (independent region loops)" : "staged (barrier)")
            + " on " + RegionWorkers.poolSize() + " worker(s), direct chunk reads "
            + (Config.directWorkerChunkReads ? "on" : "off");
    }

    private static void sendStorageSummary(List<String> lines) {
        // Reported so the differential storage check can tell which build it is talking to
        // rather than trusting the config file it was pointed at.
        StringBuilder storage = new StringBuilder("storage: shardEntityStorage=")
            .append(Config.shardEntityStorage);
        if (Config.shardEntityStorage) {
            storage.append(", ")
                .append(org.texboobcat.tessellate.region.RegionShardedEntityStorage.liveInstances())
                .append(" storage(s), ")
                .append(org.texboobcat.tessellate.region.RegionShardedEntityStorage.totalShards())
                .append(" shard(s)");
        }
        lines.add(storage.toString());
    }

    private static void sendDeferredSummary(List<String> lines) {
        // Reported because deferral silently ceasing looks exactly like deferral working.
        long callbacksDeferred = 0;
        long callbacksReplayed = 0;
        for (LevelRegionIndex index : RegionTracker.indexes()) {
            callbacksDeferred += index.deferredCallbacks().deferredCount();
            callbacksReplayed += index.deferredCallbacks().replayedCount();
        }
        lines.add(String.format(
            "deferred to main thread: %d/%d entity callback(s), %d/%d level write(s) replayed",
            callbacksReplayed, callbacksDeferred,
            org.texboobcat.tessellate.region.DeferredMainThreadWork.replayedCount(),
            org.texboobcat.tessellate.region.DeferredMainThreadWork.deferredCount()));
        lines.add(String.format(
            "near unloaded chunks: %d entity or block-entity tick(s) rerun on main, %d more kept on main, "
                + "%d player tick(s) waited for loading, %d spawn chunk(s) skipped",
            org.texboobcat.tessellate.region.EntityMainThreadRetry.retriedTicks(),
            org.texboobcat.tessellate.region.EntityMainThreadRetry.stickyTicks(),
            org.texboobcat.tessellate.region.CompatibilityTicks.playerTicksDeferredForLoading(),
            org.texboobcat.tessellate.region.ParallelNaturalSpawner.skippedUnloadedChunks()));
        lines.add(String.format("waited for loading chunks: %d entity tick(s), %d gave up",
            org.texboobcat.tessellate.region.ChunkWait.waitedTicks(),
            org.texboobcat.tessellate.region.ChunkWait.gaveUp()));
        lines.add(String.format("worker chunk cache: %d hit(s), %d miss(es)%s",
            org.texboobcat.tessellate.region.WorkerChunkCache.hits(),
            org.texboobcat.tessellate.region.WorkerChunkCache.misses(),
            org.texboobcat.tessellate.region.WorkerChunkCache.ENABLED ? "" : " (off)"));
        lines.add(String.format(
            "on main for safety: %d tick(s) that read another region's chunk, "
                + "%d mob re-path pass(es) after worker block changes (%.1f ms)",
            org.texboobcat.tessellate.region.EntityMainThreadRetry.foreignReads(),
            org.texboobcat.tessellate.region.NavigationUpdates.passes(),
            org.texboobcat.tessellate.region.NavigationUpdates.millis()));
        lines.add(String.format(
            "chunk-holder sorting: %d tick(s) reused, %d rebuilt after a change, %d mismatch(es) "
                + "found by the self-check",
            org.texboobcat.tessellate.region.ChunkTickLists.reused(),
            org.texboobcat.tessellate.region.ChunkTickLists.rebuilt(),
            org.texboobcat.tessellate.region.ChunkTickLists.mismatches()));
        lines.add(String.format(
            "ticking chunks asked: %d region list(s) on workers, %d on the main thread",
            org.texboobcat.tessellate.region.TickingChunks.filledOnWorkers(),
            org.texboobcat.tessellate.region.TickingChunks.filledOnMain()));
        lines.add(String.format(
            "scheduled-tick containers: %d full pass(es) after a region change, %d pass(es) over "
                + "new containers only",
            org.texboobcat.tessellate.region.RegionalLevelTicks.fullRehomes(),
            org.texboobcat.tessellate.region.RegionalLevelTicks.partialRehomes()));
        lines.add(String.format(
            "spawn candidates: %d fast call(s), %d compared with vanilla's, %d difference(s), %d "
                + "level(s) switched back to vanilla's check",
            org.texboobcat.tessellate.region.SpawnCandidates.fastCalls(),
            org.texboobcat.tessellate.region.SpawnCandidates.checks(),
            org.texboobcat.tessellate.region.SpawnCandidates.differences(),
            org.texboobcat.tessellate.region.SpawnCandidates.mismatches()));
        lines.add(String.format(
            "spawn-state lookups: %d skipped (type without a spawn cost), %d done, %d call(s) "
                + "compared with vanilla's, %d difference(s), %d level(s) stopped skipping",
            org.texboobcat.tessellate.region.SpawnCostLookups.skipped(),
            org.texboobcat.tessellate.region.SpawnCostLookups.lookedUp(),
            org.texboobcat.tessellate.region.SpawnCostLookups.checks(),
            org.texboobcat.tessellate.region.SpawnCostLookups.differences(),
            org.texboobcat.tessellate.region.SpawnCostLookups.stoppedLevels()));
    }

    private static int sendIndexSummary(List<String> lines, LevelRegionIndex index,
                                        boolean verbose) {
        List<Region> regions = new ArrayList<>(index.regionizer().regions());
        // Most expensive first, so the shortened list always holds the slowest regions (q24).
        regions.sort(Comparator.comparingLong(Region::costNanos).reversed()
            .thenComparing(Comparator.comparingInt(Region::sectionCount).reversed()));

        lines.add(String.format(
            "%s: %d region(s), %d ticking chunk(s), update %.3f ms, "
                + "verify %.3f ms (peak %.3f, drift %d)",
            index.levelKey(),
            index.regionizer().regionCount(),
            index.tickingChunkCount(),
            index.lastUpdateNanos() / 1_000_000.0,
            index.lastVerifyNanos() / 1_000_000.0,
            index.peakVerifyNanos() / 1_000_000.0,
            index.discrepancies()));

        int shift = index.regionizer().sectionShift();
        lines.add(String.format(
            "  sectionShift=%d (%dx%d chunks), mergeRadius=%d, merges=%d, splits=%d",
            shift,
            1 << shift,
            1 << shift,
            index.regionizer().mergeRadius(),
            index.regionizer().mergeCount(),
            index.regionizer().splitCount()));

        lines.add(String.format(
            "  entities: scoped=%s, %.3f ms total, %d orphan(s), %d misplaced (repaired)",
            Config.scopedEntityTicking,
            index.lastEntityTickNanos() / 1_000_000.0,
            index.orphanEntityCount(),
            index.entityDiscrepancies()));

        lines.add(String.format(
            "  blockentities: scoped=%s, %.3f ms grouping, %d orphan(s)",
            Config.scopedBlockEntityTicking,
            index.lastBlockEntityGroupNanos() / 1_000_000.0,
            index.orphanBlockEntityCount()));

        lines.add(String.format(
            "  throttle: %s, budget floor %.1f ms, %d region(s) throttled",
            Config.adaptiveThrottling ? "on" : "off",
            Config.regionBudgetMillis,
            index.lastThrottledRegions()));

        lines.add(String.format(
            "  parallel: %d region(s) dispatched, %d still busy (skipped), "
                + "%d unavailable-chunk miss(es)",
            index.lastParallelRegions(),
            index.lastSkippedRegions(),
            RegionTracker.unavailableChunks()));

        int shown = 0;
        for (Region region : regions) {
            if (!verbose && shown >= MAX_REGIONS_SHOWN) {
                int remaining = regions.size() - shown;
                lines.add("  ... " + remaining + " more");
                break;
            }
            shown++;
            sendRegionSummary(lines, index, region, shift);
        }
        return regions.size();
    }

    private static void sendRegionSummary(List<String> lines, LevelRegionIndex index,
                                          Region region, int shift) {
        long anySection = region.sections().iterator().nextLong();
        // section coord -> chunk coord -> block coord
        int blockX = RegionSectionPos.x(anySection) << (shift + 4);
        int blockZ = RegionSectionPos.z(anySection) << (shift + 4);
        RegionTickState state = index.stateFor(region);
        int entities = state == null ? 0 : state.entityCount();
        int blockEntities = state == null ? 0 : state.blockEntityCount();
        lines.add(String.format(
            "  region#%d: %d section(s), %d entity(s) %.3f ms, %d blockentity(s) %.3f ms, "
                + "1/%d rate (%.1f TPS), near [%d, %d], last %s, cost %.3f ms",
            region.id(), region.sectionCount(),
            entities, region.lastTickNanos() / 1_000_000.0,
            blockEntities, region.lastBlockEntityNanos() / 1_000_000.0,
            region.tickDivisor(), 20.0 / region.tickDivisor(),
            blockX, blockZ, region.lastThreadName(), region.costNanos() / 1_000_000.0));
    }

    private static int phases(CommandSourceStack source) {
        List<String> lines = new ArrayList<>();
        int activePhases = sendPhaseStats(lines) + sendBoundaryStats(lines);

        int callbackPending = 0;
        int callbackPeak = 0;
        int blockEventPending = 0;
        int blockEventPeak = 0;
        for (LevelRegionIndex index : RegionTracker.indexes()) {
            callbackPending += index.deferredCallbacks().pendingCount();
            callbackPeak += index.deferredCallbacks().peakPendingCount();
            blockEventPending += index.blockEvents().pendingCount();
            blockEventPeak += index.blockEvents().peakPendingCount();
        }
        int pending = callbackPending
            + org.texboobcat.tessellate.region.DeferredMainThreadWork.pendingCount();
        int peak = callbackPeak
            + org.texboobcat.tessellate.region.DeferredMainThreadWork.peakPendingCount();
        lines.add(String.format(
            "deferred queues: %d pending, peak %d; parallel=%s, unavailable chunks=%d",
            pending, peak, RegionTracker.parallelAllowed(), RegionTracker.unavailableChunks()));
        final int eventPending = blockEventPending;
        final int eventPeak = blockEventPeak;
        lines.add(String.format(
            "block-event queues: %d pending, peak %d", eventPending, eventPeak));
        org.texboobcat.tessellate.region.ParallelNaturalSpawner.Stats spawning =
            org.texboobcat.tessellate.region.ParallelNaturalSpawner.stats();
        lines.add(String.format(
            "spawn reservations: %d committed + %d rolled back / %d reserved, "
                + "%d rejected, %d pending (peak %d), cap violations %d, failures %d; %s",
            spawning.committed(), spawning.rolledBack(), spawning.reserved(),
            spawning.rejected(), spawning.outstanding(), spawning.peakOutstanding(),
            spawning.capViolations(), spawning.failures(),
            org.texboobcat.tessellate.region.ParallelNaturalSpawner.parallelAllowed()
                ? "parallel"
                : "serial fallback: "
                    + org.texboobcat.tessellate.region.ParallelNaturalSpawner.degradeReason()));
        sendLines(source, lines);
        return activePhases;
    }

    private static int sendPhaseStats(List<String> lines) {
        int active = 0;
        for (PhaseStats.Snapshot phase : PhaseStats.snapshots()) {
            if (phase.workerCalls() == 0 && phase.mainCalls() == 0 && phase.failures() == 0) {
                continue;
            }
            active++;
            lines.add(String.format(
                "%s: worker %d/%.3f ms, main %d/%.3f ms, peak %d, active %d, "
                    + "wait %.3f ms, failures %d",
                phase.phase().label(), phase.workerCalls(), phase.workerNanos() / 1_000_000.0,
                phase.mainCalls(), phase.mainNanos() / 1_000_000.0,
                phase.maxConcurrent(), phase.active(), phase.waitNanos() / 1_000_000.0,
                phase.failures()));
        }
        return active;
    }

    private static int sendBoundaryStats(List<String> lines) {
        int active = 0;
        for (MainThreadBoundaries.Snapshot boundary : MainThreadBoundaries.snapshots()) {
            if (boundary.queued() == 0 && boundary.directCalls() == 0
                && boundary.queuedFailures() == 0 && boundary.directFailures() == 0) {
                continue;
            }
            active++;
            lines.add(String.format(
                "boundary %s: queued %d, replayed %d, direct %d, pending %d, "
                    + "main %.3f ms, failures %d/%d, balanced=%s, last %s",
                boundary.boundary().label(), boundary.queued(), boundary.replayed(),
                boundary.directCalls(), boundary.pending(),
                boundary.mainNanos() / 1_000_000.0, boundary.queuedFailures(),
                boundary.directFailures(), boundary.balanced(), boundary.lastSource()));
        }
        return active;
    }

    private static int violations(CommandSourceStack source) {
        ViolationLog log = RegionTracker.violations();
        long total = log.total();
        if (total == 0) {
            source.sendSuccess(() -> Component.literal("tessellate: no ownership violations recorded"), false);
            return 0;
        }

        List<String> lines = new ArrayList<>();
        lines.add(String.format(
            "tessellate: %d violation(s) across %d distinct site(s), ownership audit: %s",
            total, log.distinctSites(), Config.ownershipAudit.name().toLowerCase(java.util.Locale.ROOT)));
        if (log.unsampled() > 0) {
            lines.add(String.format("  %d of these were counted without a stack trace (sampled to keep ticks fast)",
                log.unsampled()));
        }

        int shown = 0;
        for (ViolationLog.Entry entry : log.entries()) {
            if (shown++ >= MAX_VIOLATION_SITES_SHOWN) {
                break;
            }
            lines.add(String.format(
                "  x%d region#%d %s %s [%d, %d] by %s at %s",
                entry.count(), entry.regionId(), entry.mode(), entry.levelKey(),
                entry.chunkX(), entry.chunkZ(), entry.subject(), entry.site()));
        }
        sendLines(source, lines);
        return (int) Math.min(total, Integer.MAX_VALUE);
    }

    private static int demoted(CommandSourceStack source) {
        int count = TypeFallback.count();
        List<String> lines = new ArrayList<>();
        if (count == 0) {
            lines.add("tessellate: no entity or block entity types moved to the main thread");
        } else {
            lines.add(String.format("tessellate: %d type(s) moved to the main thread this session:",
                count));
            lines.addAll(TypeFallback.describeAll());
        }
        lines.add(String.format("  chunk-save marks handed to the main thread: %d",
            SharedStateHandoff.queuedUnsavedChunks()));
        long races = SharedStateHandoff.races();
        lines.add(races == 0 ? "  shared-state races: none"
            : String.format("  shared-state races: %d (last: %s)", races,
                SharedStateHandoff.lastRace()));
        sendLines(source, lines);
        return count;
    }

    private static void sendLines(CommandSourceStack source, List<String> lines) {
        String response = String.join("\n", lines);
        source.sendSuccess(() -> Component.literal(response), false);
    }

    private static int clearViolations(CommandSourceStack source) {
        RegionTracker.violations().clear();
        source.sendSuccess(() -> Component.literal("tessellate: violation log cleared"), false);
        return 1;
    }

    private static int toggleVisualization(CommandSourceStack source)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        return setVisualization(source, !VISUALIZERS.contains(player.getUUID()));
    }

    private static int setVisualization(CommandSourceStack source, boolean enabled)
        throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        if (enabled) {
            VISUALIZERS.add(player.getUUID());
        } else {
            VISUALIZERS.remove(player.getUUID());
            player.sendSystemMessage(Component.empty(), true);
            if (NetworkManager.canPlayerReceive(player, RegionVisualizationPayload.TYPE)) {
                NetworkManager.sendToPlayer(player, RegionVisualizationPayload.disabled());
            }
        }
        String backend = enabled
            ? NetworkManager.canPlayerReceive(player, RegionVisualizationPayload.TYPE)
                ? " (GPU overlay)" : " (particle fallback)"
            : "";
        source.sendSuccess(() -> Component.literal(
            "tessellate: region visualization " + (enabled ? "enabled" : "disabled") + backend), false);
        return 1;
    }

    // Modded clients get the GPU overlay; unmodified clients retain native particles.
    public static void tickVisualization(ServerLevel level) {
        if (VISUALIZERS.isEmpty() || level.getGameTime() % 10 != 0) {
            return;
        }
        LevelRegionIndex index = RegionTracker.index(level);
        if (index == null) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            if (VISUALIZERS.contains(player.getUUID())) {
                visualize(index, player);
            }
        }
    }

    private static void visualize(LevelRegionIndex index, ServerPlayer player) {
        ChunkPos chunk = player.chunkPosition();
        Region region = index.regionForChunk(chunk);
        boolean gpuOverlay = NetworkManager.canPlayerReceive(player, RegionVisualizationPayload.TYPE);
        if (gpuOverlay) {
            NetworkManager.sendToPlayer(player, visualizationSnapshot(index, chunk, region));
        }
        if (region == null) {
            player.sendSystemMessage(Component.literal(String.format(
                "Tessellate | chunk [%d, %d] | no active region (main thread)", chunk.x(), chunk.z())),
                true);
            return;
        }

        int shift = index.regionizer().sectionShift();
        long cell = RegionSectionPos.fromChunk(chunk.x(), chunk.z(), shift);
        int cellSize = 1 << (shift + 4);
        int cellX = RegionSectionPos.x(cell) * cellSize;
        int cellZ = RegionSectionPos.z(cell) * cellSize;
        double y = Math.floor(player.getY()) + 0.05;
        if (!gpuOverlay) {
            DustParticleOptions regionParticle = region.lastWorkerIndex() < 0
                ? IDLE_PARTICLE
                : WORKER_PARTICLES[Math.floorMod(region.lastWorkerIndex(), WORKER_PARTICLES.length)];
            drawSquare(player.level(), player, regionParticle, cellX, cellZ, cellSize,
                Math.max(4, cellSize / 32), y);
            drawSquare(player.level(), player, CHUNK_PARTICLE,
                chunk.getMinBlockX(), chunk.getMinBlockZ(), 16, 2, y);
        }
        player.sendSystemMessage(Component.literal(String.format(
            "Tessellate | region #%d | last worker T%d (pooled) | chunk [%d, %d] | rate 1/%d",
            region.id(), region.lastWorkerIndex(), chunk.x(), chunk.z(), region.tickDivisor())), true);
    }

    private static RegionVisualizationPayload visualizationSnapshot(LevelRegionIndex index,
                                                                     ChunkPos playerChunk,
                                                                     Region currentRegion) {
        List<RegionVisualizationPayload.Cell> cells = new ArrayList<>();
        for (Region region : index.regionizer().regions()) {
            int worker = region.lastWorkerIndex();
            int divisor = region.tickDivisor();
            float millis = (region.lastTickNanos() + region.lastBlockEntityNanos()) / 1_000_000.0F;
            for (it.unimi.dsi.fastutil.longs.LongIterator iterator = region.sections().iterator();
                 iterator.hasNext(); ) {
                cells.add(new RegionVisualizationPayload.Cell(iterator.nextLong(), region.id(),
                    worker, divisor, millis));
            }
        }
        long playerCell = RegionSectionPos.fromChunk(playerChunk.x(), playerChunk.z(),
            index.regionizer().sectionShift());
        int playerCellX = RegionSectionPos.x(playerCell);
        int playerCellZ = RegionSectionPos.z(playerCell);
        cells.sort(Comparator.comparingLong(cell -> {
            long dx = (long) RegionSectionPos.x(cell.section()) - playerCellX;
            long dz = (long) RegionSectionPos.z(cell.section()) - playerCellZ;
            return dx * dx + dz * dz;
        }));
        if (cells.size() > RegionVisualizationPayload.MAX_CELLS) {
            cells = new ArrayList<>(cells.subList(0, RegionVisualizationPayload.MAX_CELLS));
        }
        return new RegionVisualizationPayload(true, index.regionizer().sectionShift(),
            currentRegion == null ? -1 : currentRegion.id(), index.lastParallelRegions(),
            index.regionizer().mergeCount(), index.regionizer().splitCount(), cells);
    }

    private static void drawSquare(ServerLevel level, ServerPlayer player,
                                   DustParticleOptions particle, int minX, int minZ,
                                   int size, int step, double y) {
        for (int offset = 0; offset <= size; offset += step) {
            sendParticle(level, player, particle, minX + offset, y, minZ);
            sendParticle(level, player, particle, minX + offset, y, minZ + size);
            sendParticle(level, player, particle, minX, y, minZ + offset);
            sendParticle(level, player, particle, minX + size, y, minZ + offset);
        }
    }

    private static void sendParticle(ServerLevel level, ServerPlayer player,
                                     DustParticleOptions particle, double x, double y, double z) {
        level.sendParticles(player, particle, true, false, x, y, z, 1, 0.0, 0.0, 0.0, 0.0);
    }

    private static DustParticleOptions dust(float red, float green, float blue) {
        return new DustParticleOptions(((int) (red * 255) << 16) | ((int) (green * 255) << 8) | (int) (blue * 255), 1.0F);
    }

}
