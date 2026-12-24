package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.biome.MobSpawnSettings;
import org.slf4j.Logger;

// Vanilla's NaturalSpawner.createState asks for the spawn settings at every counted entity's block
// (the environment attribute NATURAL_MOB_SPAWNS, full-resolution biomes) and uses them only for
// getMobSpawnCost(the entity's type). In vanilla 26.3 only a few Nether biomes give any type a
// spawn cost, so for almost every entity the answer is null (q28: the lookup is about 45% of
// spawn-state, 3 ms a tick; createstate-breakdown). This collects once per level the types that
// the dimension or any biome gives a cost, and for any other type returns the attribute's default
// settings, which give it no cost either, without the lookup. createState itself stays vanilla's.
// A mod or data pack can change the attribute in ways the set does not see (a timeline layer), so
// the first call and every CHECK_INTERVAL calls look every entity up as vanilla does, use those
// values and compare the costs; three such calls in a row with a difference stop the skipping for
// this level until the restart (the same rule as SpawnCandidates, review-mt29 V1).
public final class SpawnCostLookups {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHECK_INTERVAL = 200;
    private static final int DIFFERENCES_TO_STOP = 3;
    private static final AtomicLong SKIPPED = new AtomicLong();
    private static final AtomicLong LOOKED_UP = new AtomicLong();
    private static final AtomicLong CHECKED = new AtomicLong();
    private static final AtomicLong DIFFERENCES = new AtomicLong();
    private static final AtomicLong STOPPED = new AtomicLong();

    // Tests set this to compare every call with vanilla.
    public static boolean checkEveryCall;

    // The level whose createState is running, set only on the thread that runs it.
    @Nullable
    private static SpawnCostLookups current;
    @Nullable
    private static Thread currentThread;

    @Nullable
    private Set<EntityType<?>> typesWithCost;
    private MobSpawnSettings noCost = MobSpawnSettings.EMPTY;
    private boolean checking;
    private boolean differed;
    private boolean stopped;
    private int differencesInARow;
    private int callsSinceCheck = CHECK_INTERVAL;

    // Main thread, right before createState; finish() must follow, also when createState throws.
    public void begin(ServerLevel level) {
        if (this.stopped) {
            return;
        }
        if (this.typesWithCost == null) {
            this.typesWithCost = collectTypesWithCost(level);
            this.noCost = EnvironmentAttributes.NATURAL_MOB_SPAWNS.defaultValue();
        }
        this.differed = false;
        this.checking = checkEveryCall || ++this.callsSinceCheck >= CHECK_INTERVAL;
        if (this.checking) {
            this.callsSinceCheck = 0;
        }
        current = this;
        currentThread = Thread.currentThread();
    }

    // Every type that the attribute's default, this level's dimension, or the dimension with any
    // biome on top gives a spawn cost. Biomes of other dimensions only make the set larger.
    // Public for the GameTest spawnStateLookupsMatchVanilla.
    public static Set<EntityType<?>> collectTypesWithCost(ServerLevel level) {
        EnvironmentAttribute<MobSpawnSettings> attribute = EnvironmentAttributes.NATURAL_MOB_SPAWNS;
        Set<EntityType<?>> types = new ReferenceOpenHashSet<>();
        MobSpawnSettings base = attribute.defaultValue();
        types.addAll(base.allSpawnCosts().keySet());
        MobSpawnSettings dimension = level.dimensionType().attributes().applyModifier(attribute, base);
        types.addAll(dimension.allSpawnCosts().keySet());
        level.registryAccess().lookupOrThrow(Registries.BIOME).listElements().forEach(biome ->
            types.addAll(biome.value().getAttributes().applyModifier(attribute, dimension)
                .allSpawnCosts().keySet()));
        LOGGER.debug("tessellate: {} entity type(s) have a spawn cost in {}", types.size(),
            level.dimension());
        return types;
    }

    // Called from createState's per-entity lookup; vanilla is the original lookup.
    public static Object valueFor(Entity entity, Supplier<Object> vanilla) {
        SpawnCostLookups lookups = current;
        if (lookups == null || currentThread != Thread.currentThread()) {
            return vanilla.get();
        }
        return lookups.take(entity, vanilla);
    }

    private Object take(Entity entity, Supplier<Object> vanilla) {
        EntityType<?> type = entity.getType();
        if (this.typesWithCost.contains(type)) {
            LOOKED_UP.incrementAndGet();
            return vanilla.get();
        }
        if (this.checking) {
            Object reference = vanilla.get();
            if (!(reference instanceof MobSpawnSettings settings)
                || !Objects.equals(settings.getMobSpawnCost(type), this.noCost.getMobSpawnCost(type))) {
                this.differed = true;
            }
            return reference;
        }
        SKIPPED.incrementAndGet();
        return this.noCost;
    }

    // Main thread, after createState returned or threw.
    public void finish() {
        if (current != this) {
            return;
        }
        current = null;
        currentThread = null;
        if (!this.checking) {
            return;
        }
        CHECKED.incrementAndGet();
        if (!this.differed) {
            this.differencesInARow = 0;
            return;
        }
        DIFFERENCES.incrementAndGet();
        this.callsSinceCheck = CHECK_INTERVAL;
        if (++this.differencesInARow >= DIFFERENCES_TO_STOP) {
            this.stopped = true;
            STOPPED.incrementAndGet();
            LOGGER.warn("tessellate: an entity type that no biome gives a spawn cost had one in {} "
                + "spawn-state calls in a row; another mod probably changes the spawn settings, so "
                + "this level looks every entity up as vanilla does from now on", DIFFERENCES_TO_STOP);
        }
    }

    public static long skipped() {
        return SKIPPED.get();
    }

    public static long lookedUp() {
        return LOOKED_UP.get();
    }

    public static long checks() {
        return CHECKED.get();
    }

    public static long differences() {
        return DIFFERENCES.get();
    }

    public static long stoppedLevels() {
        return STOPPED.get();
    }
}
