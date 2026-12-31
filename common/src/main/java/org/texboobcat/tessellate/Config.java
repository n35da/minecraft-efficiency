package org.texboobcat.tessellate;

import org.texboobcat.tessellate.api.TessellateApiInternal;
import org.texboobcat.tessellate.guard.Ownership;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

public final class Config {

    public static final List<String> DEFAULT_MAIN_THREAD_ENTITIES =
        List.of("creaturefeature:toadstool",
            // Contraptions, trains and packages share networks and lists across the whole world.
            // Railways is Steam 'n' Rails: conductors and its own bogeys on Create's trains.
            "create:*", "railways:*",
            // Villagers read and change village, family and residency maps shared by all levels.
            "mca:*");
    // TechReborn 6.2.2 keeps working state in static fields and shared objects: the cable
    // manager's lists for one network at a time (review-mt22 R1), and one energy store per player
    // behind every interdimensional storage block in any region or dimension (part 4, S1). All of
    // its block entities tick on the main thread; "modid:*" names every type of a mod.
    public static final List<String> DEFAULT_MAIN_THREAD_BLOCK_ENTITIES =
        List.of("techreborn:*",
            // Kinetic networks, trains and schematics live in maps shared by all levels.
            "create:*", "mca:*");
    public static final String DEFAULT_COMPATIBILITY_RULES_ENDPOINT =
        "https://kuisavsedtdbmuroharj.supabase.co/rest/v1/"
            + "tessellate_entity_compatibility_rules";
    public static final String DEFAULT_COMPATIBILITY_FEATURE_RULES_ENDPOINT =
        "https://kuisavsedtdbmuroharj.supabase.co/rest/v1/"
            + "tessellate_mod_compatibility_rules";
    public static final String COMPATIBILITY_REPORT_FUNCTION_ENDPOINT =
        "https://kuisavsedtdbmuroharj.supabase.co/functions/v1/tessellate-report";
    public static final String LEGACY_COMPATIBILITY_REPORT_ENDPOINT =
        "https://kuisavsedtdbmuroharj.supabase.co/rest/v1/"
            + "tessellate_compatibility_reports";
    public static final String DEFAULT_COMPATIBILITY_RULES_API_KEY =
        "sb_publishable_9rG9js2JGBznNNHWKVphpQ__IRClqQd";
    private static final Pattern MOD_ID = Pattern.compile("[a-z][a-z0-9_]{1,63}");

    private static final Values DEFAULTS = new Values(
        true, 2, 2, 200,
        true, true, true, true,
        true, 25.0, 45.0, 2.0, 16,
        true, false, true, true, true, false,
        0, true, false, DEFAULT_MAIN_THREAD_ENTITIES, false, false, false);

    // This fork never sends anything off the machine unless the server owner sets an endpoint.
    // The upstream project's endpoints stay as named constants only so that a config file written
    // by upstream Tessellate is recognised and switched off rather than silently honoured.
    public static final String DEFAULT_REPORT_ENDPOINT = "";
    public static final String DEFAULT_RULES_ENDPOINT = "";
    public static final String DEFAULT_API_KEY = "";
    private static final List<String> UPSTREAM_ENDPOINTS = List.of(
        DEFAULT_COMPATIBILITY_RULES_ENDPOINT, DEFAULT_COMPATIBILITY_FEATURE_RULES_ENDPOINT,
        COMPATIBILITY_REPORT_FUNCTION_ENDPOINT, LEGACY_COMPATIBILITY_REPORT_ENDPOINT);
    public static final Ownership.AuditMode DEFAULT_OWNERSHIP_AUDIT = Ownership.AuditMode.DEMOTE;
    public static final boolean DEFAULT_PER_TYPE_FALLBACK = true;

    public static boolean regionsEnabled;
    public static int sectionShift;
    public static int mergeRadius;
    public static int verifyIntervalTicks;
    public static boolean scopedEntityTicking;
    public static boolean scopedBlockEntityTicking;
    public static boolean scopedScheduledTicks;
    public static boolean scopedBlockEvents;
    public static boolean adaptiveThrottling;
    public static double regionBudgetMillis;
    public static double targetTickMillis;
    public static double minThrottleMillis;
    public static int maxTickDivisor;
    public static boolean shardEntityStorage;
    public static boolean assertShardOwnership;
    public static boolean parallelTicking;
    public static boolean directWorkerChunkReads;
    public static boolean parallelNaturalSpawning;
    public static boolean asyncRegionLoops;
    public static int workerThreads;
    public static boolean threadLocalRandom;
    public static boolean serializeEntityTicks;
    public static List<String> mainThreadEntities;
    public static boolean diagnoseEntitySectionRaces;
    public static boolean strictGuard;
    public static boolean logRegionChanges;
    public static List<String> forceSerialMods;
    // Level fields that a mod adds with a mixin and changes from entity ticks; each named Set or
    // Map is swapped for a concurrent one when the level loads (S13).
    public static List<String> concurrentLevelFields = List.of();
    public static List<String> mainThreadBlockEntities = List.of();
    private static final java.util.regex.Pattern FIELD_NAME =
        java.util.regex.Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]{0,127}");
    public static String compatibilityReportEndpoint;
    public static String compatibilityReportApiKey;
    public static String compatibilityRulesEndpoint;
    public static String compatibilityRulesApiKey;
    // Item 2: the world-access audit on region workers. See Ownership.AuditMode.
    public static Ownership.AuditMode ownershipAudit;
    // Item 3: a worker failure in one entity or block-entity type moves only that type to the
    // main-thread phase, instead of turning parallel ticking off for the whole session.
    public static boolean perTypeFallback;
    // An entity that already asked a worker for an unloaded chunk reruns on the main thread. If
    // that rerun asks to load a full chunk that is not loaded, the entity waits a few ticks while
    // the chunk loads in the background instead of the whole server waiting for it (q45: 3 to 5 s
    // freezes from a modded whale at the edge of the loaded area). False is vanilla's behaviour.
    public static final boolean DEFAULT_WAIT_FOR_UNLOADED_CHUNKS = true;
    public static boolean waitForUnloadedChunks = DEFAULT_WAIT_FOR_UNLOADED_CHUNKS;

    static {
        reset();
    }

    private Config() {
    }

    public static boolean parallelTickingConfigured() {
        return parallelTicking && shardEntityStorage && threadLocalRandom;
    }

    public static void reset() {
        apply(DEFAULTS);
        configureCompatibility(List.of(), DEFAULT_REPORT_ENDPOINT, DEFAULT_API_KEY);
        configureCompatibilityRules(DEFAULT_RULES_ENDPOINT, DEFAULT_API_KEY);
        configureMainThreadBlockEntities(DEFAULT_MAIN_THREAD_BLOCK_ENTITIES);
        configureLevelFields(List.of());
        configureSafety(DEFAULT_OWNERSHIP_AUDIT, DEFAULT_PER_TYPE_FALLBACK);
        configureChunkWait(DEFAULT_WAIT_FOR_UNLOADED_CHUNKS);
    }

    public static void configureChunkWait(boolean wait) {
        waitForUnloadedChunks = wait;
    }

    public static void configureSafety(Ownership.AuditMode audit, boolean typeFallback) {
        ownershipAudit = Objects.requireNonNull(audit, "audit");
        perTypeFallback = typeFallback;
        Ownership.configureAudit(audit);
    }

    // True for an endpoint that belongs to the upstream project's hosted service.
    public static boolean isUpstreamEndpoint(String endpoint) {
        return UPSTREAM_ENDPOINTS.contains(endpoint);
    }

    public static void configureCompatibility(List<String> serialMods, String reportEndpoint,
                                              String reportApiKey) {
        forceSerialMods = Objects.requireNonNull(serialMods, "serialMods").stream()
            .filter(Objects::nonNull)
            .filter(id -> MOD_ID.matcher(id).matches())
            .distinct()
            .toList();
        String endpoint = Objects.requireNonNull(reportEndpoint, "reportEndpoint").strip();
        String apiKey = Objects.requireNonNull(reportApiKey, "reportApiKey").strip();
        if (isUpstreamEndpoint(endpoint)) {
            endpoint = "";
            apiKey = "";
        }
        compatibilityReportEndpoint = endpoint;
        compatibilityReportApiKey = apiKey;
    }

    public static void configureMainThreadBlockEntities(List<String> ids) {
        mainThreadBlockEntities = List.copyOf(Objects.requireNonNull(ids, "ids"));
        TessellateApiInternal.configureMainThreadBlockEntities(mainThreadBlockEntities);
    }

    public static void configureLevelFields(List<String> fields) {
        concurrentLevelFields = Objects.requireNonNull(fields, "fields").stream()
            .filter(Objects::nonNull)
            .map(String::strip)
            .filter(name -> FIELD_NAME.matcher(name).matches())
            .distinct()
            .toList();
    }

    public static void configureCompatibilityRules(String endpoint, String apiKey) {
        String rulesEndpoint = Objects.requireNonNull(endpoint, "endpoint").strip();
        String rulesKey = Objects.requireNonNull(apiKey, "apiKey").strip();
        if (isUpstreamEndpoint(rulesEndpoint)) {
            rulesEndpoint = "";
            rulesKey = "";
        }
        compatibilityRulesEndpoint = rulesEndpoint;
        compatibilityRulesApiKey = rulesKey;
    }

    public static void apply(final Values values) {
        Objects.requireNonNull(values, "values");
        regionsEnabled = values.regionsEnabled();
        sectionShift = values.sectionShift();
        mergeRadius = values.mergeRadius();
        verifyIntervalTicks = values.verifyIntervalTicks();
        scopedEntityTicking = values.scopedEntityTicking();
        scopedBlockEntityTicking = values.scopedBlockEntityTicking();
        scopedScheduledTicks = values.scopedScheduledTicks();
        scopedBlockEvents = values.scopedBlockEvents();
        adaptiveThrottling = values.adaptiveThrottling();
        regionBudgetMillis = values.regionBudgetMillis();
        targetTickMillis = values.targetTickMillis();
        minThrottleMillis = values.minThrottleMillis();
        maxTickDivisor = values.maxTickDivisor();
        shardEntityStorage = values.shardEntityStorage();
        assertShardOwnership = values.assertShardOwnership();
        parallelTicking = values.parallelTicking();
        directWorkerChunkReads = values.directWorkerChunkReads();
        parallelNaturalSpawning = values.parallelNaturalSpawning();
        asyncRegionLoops = values.asyncRegionLoops();
        workerThreads = values.workerThreads();
        threadLocalRandom = values.threadLocalRandom();
        serializeEntityTicks = values.serializeEntityTicks();
        mainThreadEntities = List.copyOf(values.mainThreadEntities());
        TessellateApiInternal.configureMainThreadEntities(mainThreadEntities);
        diagnoseEntitySectionRaces = values.diagnoseEntitySectionRaces();
        strictGuard = values.strictGuard();
        logRegionChanges = values.logRegionChanges();
    }

    public record Values(boolean regionsEnabled, int sectionShift, int mergeRadius,
                         int verifyIntervalTicks, boolean scopedEntityTicking,
                         boolean scopedBlockEntityTicking, boolean scopedScheduledTicks,
                         boolean scopedBlockEvents, boolean adaptiveThrottling,
                         double regionBudgetMillis, double targetTickMillis,
                         double minThrottleMillis, int maxTickDivisor,
                         boolean shardEntityStorage, boolean assertShardOwnership,
                         boolean parallelTicking, boolean directWorkerChunkReads,
                         boolean parallelNaturalSpawning, boolean asyncRegionLoops,
                         int workerThreads, boolean threadLocalRandom,
                         boolean serializeEntityTicks,
                         List<String> mainThreadEntities,
                         boolean diagnoseEntitySectionRaces, boolean strictGuard,
                         boolean logRegionChanges) {
    }
}
