package org.texboobcat.tessellate;

import com.mojang.logging.LogUtils;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.TickEvent;
import dev.architectury.platform.Platform;
import dev.architectury.utils.Env;
import org.slf4j.Logger;
import org.texboobcat.tessellate.api.TessellateApiInternal;
import org.texboobcat.tessellate.command.TessellateCommand;
import org.texboobcat.tessellate.network.TessellateNetwork;
import org.texboobcat.tessellate.region.CompatibilityTicks;
import org.texboobcat.tessellate.region.ParallelNaturalSpawner;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.TypeFallback;

import java.util.TreeSet;

public final class Tessellate {

    public static final String MODID = "tessellate";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static boolean initialized;

    private Tessellate() {
    }

    public static synchronized void init() {
        if (initialized) {
            return;
        }
        initialized = true;

        TypeFallback.installAuditHooks();

        if (Platform.getEnvironment() == Env.SERVER) {
            TessellateNetwork.registerServerPayload();
        }

        LifecycleEvent.SERVER_LEVEL_LOAD.register(serverLevel -> {
            RegionTracker.onLevelLoad(serverLevel);
            LOGGER.info("tessellate: tracking regions in {}", serverLevel.dimension().identifier());
        });
        LifecycleEvent.SERVER_LEVEL_UNLOAD.register(RegionTracker::onLevelUnload);

        TickEvent.SERVER_LEVEL_PRE.register(serverLevel -> {
            RegionTracker.onLevelTick(serverLevel);
            TessellateCommand.tickVisualization(serverLevel);
        });

        LifecycleEvent.SERVER_STARTING.register(server -> RegionTracker.serverStarting());

        LifecycleEvent.SERVER_STARTED.register(server -> {
            org.texboobcat.tessellate.diag.StallWatchdog.start(java.nio.file.Path.of("").toAbsolutePath());
            CompatibilityReporter.setServer(server);
            applyRemoteCompatibilityRules();
            reportConfiguredBlockEntities();
            reportOtherWrappers();
            reportCompatibilityFixes();
        });

        LifecycleEvent.SERVER_STOPPED.register(server -> {
            org.texboobcat.tessellate.diag.StallWatchdog.stop();
            CompatibilityReporter.setServer(null);
            RegionWorkers.stop();
            RegionTracker.reset();
            TessellateApiInternal.configureRemoteMainThreadEntities(java.util.List.of());
            TessellateApiInternal.configureRemoteMainThreadBlockEntities(java.util.List.of());
            CompatibilityTicks.configureRemoteEntitySerialization(false);
        });

        CommandRegistrationEvent.EVENT.register((dispatcher, registry, selection) ->
            TessellateCommand.register(dispatcher));
    }

    // Says which configured block entities are kept on the main thread, and which ids match no
    // registered type (a typo, or a mod that is not installed).
    private static void reportConfiguredBlockEntities() {
        // An id whose mod is not installed is expected (the default names TechReborn's cable);
        // only one whose mod is installed points at a typo or a renamed type.
        java.util.List<String> missing = TessellateApiInternal.unregisteredConfiguredBlockEntities()
            .stream()
            .filter(id -> dev.architectury.platform.Platform.isModLoaded(id.substring(0, id.indexOf(':'))))
            .toList();
        java.util.List<String> unregistered =
            TessellateApiInternal.unregisteredConfiguredBlockEntities();
        java.util.List<String> applied = Config.mainThreadBlockEntities.stream()
            .filter(id -> !unregistered.contains(id))
            .filter(id -> net.minecraft.resources.Identifier.tryParse(
                id.endsWith(":*") ? id.substring(0, id.length() - 1) + "x" : id) != null)
            .filter(id -> !id.endsWith(":*") || dev.architectury.platform.Platform.isModLoaded(
                id.substring(0, id.length() - 2)))
            .toList();
        if (!applied.isEmpty()) {
            LOGGER.info("tessellate: ticking block entities on the main thread: {}",
                String.join(", ", applied));
        }
        if (!missing.isEmpty()) {
            LOGGER.warn("tessellate: mainThreadBlockEntities names no registered type for: {}",
                String.join(", ", missing));
        }
        // Neither an id nor modid:*, so nothing it names is kept on the main thread (R5).
        java.util.List<String> unreadable = Config.mainThreadBlockEntities.stream()
            .filter(id -> net.minecraft.resources.Identifier.tryParse(
                id.endsWith(":*") ? id.substring(0, id.length() - 1) + "x" : id) == null)
            .toList();
        if (!unreadable.isEmpty()) {
            LOGGER.warn("tessellate: mainThreadBlockEntities entries that are neither a block "
                + "entity id nor modid:* are ignored: {}", String.join(", ", unreadable));
        }
    }

    // Other mods that wrap calls inside the level tick: Tessellate runs their wrapper through the
    // original call on its serial paths, but not on its parallel ones (S14).
    private static void reportOtherWrappers() {
        java.util.List<String> others = new java.util.ArrayList<>();
        try {
            others.addAll(org.texboobcat.tessellate.diag.MixinNeighbours.wrappers(
                net.minecraft.server.level.ServerLevel.class, "org.texboobcat.tessellate."));
            others.addAll(org.texboobcat.tessellate.diag.MixinNeighbours.wrappers(
                net.minecraft.world.level.Level.class, "org.texboobcat.tessellate."));
        } catch (LinkageError | RuntimeException e) {
            // getDeclaredMethods loads every type another mod's method names; one missing on this
            // side must not stop a server for a log line (review-mt23 R5).
            LOGGER.info("tessellate: skipped the scan for other mods' level-tick wrappers ({})",
                e.toString());
            return;
        }
        if (!others.isEmpty()) {
            LOGGER.info("tessellate: other mods also wrap calls in the level tick (check them if "
                + "the level behaves differently with Tessellate): {}", String.join(", ", others));
        }
    }

    // Fixes for other mods apply only when Mixin loads the class, which may happen late or never
    // in a test, so load each installed target now (without running its static initializer) and
    // say whether Tessellate's handlers are in it (review-mt24 T3).
    private static final String[] COMPAT_TARGETS = {
        "net.blay09.mods.waystones.core.WarpPortalManager",
        "de.ambertation.wover.block.api.redstone.DiscoNetworks",
        "de.ambertation.wover.challenge.impl.ChallengeRuns",
        "reborncore.common.misc.world.ChunkPosMultiMap",
    };

    private static void reportCompatibilityFixes() {
        for (String target : COMPAT_TARGETS) {
            Class<?> type;
            try {
                type = Class.forName(target, false, Tessellate.class.getClassLoader());
            } catch (ClassNotFoundException | LinkageError e) {
                continue;
            }
            boolean applied = false;
            try {
                for (java.lang.reflect.Method method : type.getDeclaredMethods()) {
                    applied |= method.getName().contains("tessellate$");
                }
            } catch (LinkageError | RuntimeException e) {
                LOGGER.info("tessellate: could not check the compatibility fix in {} ({})", target,
                    e.toString());
                continue;
            }
            if (applied) {
                LOGGER.info("tessellate: compatibility fix applied to {}", target);
            } else {
                LOGGER.warn("tessellate: compatibility fix NOT applied to {}; that mod's version may "
                    + "have changed, so report it", target);
            }
        }
    }

    private static void applyRemoteCompatibilityRules() {
        var remoteRules = CompatibilityReporter.loadRemoteRules();
        TessellateApiInternal.configureRemoteMainThreadEntities(remoteRules.mainThreadEntities());
        TessellateApiInternal.configureRemoteMainThreadBlockEntities(
            remoteRules.mainThreadBlockEntities());
        CompatibilityTicks.configureRemoteEntitySerialization(
            !remoteRules.serializeEntityTickMods().isEmpty());
        if (!remoteRules.mainThreadEntities().isEmpty()) {
            LOGGER.info("tessellate: applying {} remote main-thread entity exclusion(s): {}",
                remoteRules.mainThreadEntities().size(),
                String.join(", ", remoteRules.mainThreadEntities()));
        }
        if (!remoteRules.mainThreadBlockEntities().isEmpty()) {
            LOGGER.info("tessellate: applying {} remote main-thread block-entity exclusion(s): {}",
                remoteRules.mainThreadBlockEntities().size(),
                String.join(", ", remoteRules.mainThreadBlockEntities()));
        }
        if (!remoteRules.serializeEntityTickMods().isEmpty()) {
            LOGGER.info("tessellate: serializing entity ticks for loaded mod(s): {}",
                String.join(", ", remoteRules.serializeEntityTickMods()));
        }
        if (!remoteRules.serialNaturalSpawningMods().isEmpty()) {
            ParallelNaturalSpawner.forceSerial("remote compatibility override for loaded mod(s): "
                + String.join(", ", remoteRules.serialNaturalSpawningMods()));
            LOGGER.info("tessellate: using serial natural spawning for loaded mod(s): {}",
                String.join(", ", remoteRules.serialNaturalSpawningMods()));
        }
        if (Config.regionsEnabled && Config.parallelTickingConfigured()) {
            applySerialRegionRules(remoteRules);
        }
    }

    private static void applySerialRegionRules(CompatibilityReporter.RemoteRules remoteRules) {
        var forcedSerialMods = new TreeSet<>(CompatibilityReporter.loadedForcedSerialMods());
        forcedSerialMods.addAll(remoteRules.serialRegionMods());
        if (forcedSerialMods.isEmpty()) {
            RegionWorkers.start();
            LOGGER.info("tessellate: parallel region ticking enabled ({} mode, ownership audit: {}, "
                + "per-type fallback: {}).", Config.asyncRegionLoops ? "async" : "wait-for-all-regions",
                Config.ownershipAudit.name().toLowerCase(java.util.Locale.ROOT),
                Config.perTypeFallback ? "on" : "off");
        } else {
            RegionTracker.forceSerial("configured compatibility override for loaded mod(s): "
                + String.join(", ", forcedSerialMods));
        }
    }
}
