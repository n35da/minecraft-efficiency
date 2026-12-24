package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.biome.MobSpawnSettings;
import org.slf4j.Logger;

// Vanilla's NaturalSpawner.createState asks for the spawn settings at every counted entity's block
// (the environment attribute NATURAL_MOB_SPAWNS, which uses full-resolution biomes, so eight
// noise-biome reads each), one entity after another on the main thread (q28: spawn-state 6.9 ms a
// tick). This looks the same values up on the region workers just before createState, for the same
// entities at the same blocks in the same order, and createState then takes them in that order:
// nothing changes the world in between, and the lookup only reads. createState itself stays
// vanilla's, so mods that change it still apply; an entity that is not in the prepared list, or is
// at another block, is asked of vanilla as before. The first call and every CHECK_INTERVAL calls
// ask vanilla for every entity as well, use vanilla's values and compare the spawn costs; three
// calls in a row with a difference, or three in which createState never asked for a prepared value,
// stop the preparing for this level until the restart.
public final class SpawnStatePrefetch {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHECK_INTERVAL = 200;
    private static final int STRIKES_TO_STOP = 3;
    private static final AtomicLong PREPARED = new AtomicLong();
    private static final AtomicLong USED = new AtomicLong();
    private static final AtomicLong ASKED_OF_VANILLA = new AtomicLong();
    private static final AtomicLong CHECKED = new AtomicLong();
    private static final AtomicLong DIFFERENCES = new AtomicLong();
    private static final AtomicLong STOPPED = new AtomicLong();

    // Fewer entities than this per task are not worth a worker; tests lower it.
    public static int minPerTask = 256;
    // Tests set this to compare every call with vanilla.
    public static boolean checkEveryCall;

    // The prefetch createState is running with, set only on the thread that prepared it.
    @Nullable
    private static SpawnStatePrefetch current;
    @Nullable
    private static Thread currentThread;

    private Entity[] entities = new Entity[256];
    private BlockPos[] positions = new BlockPos[256];
    private MobSpawnSettings[] values = new MobSpawnSettings[256];
    private int count;
    private int cursor;
    private boolean checking;
    private boolean differed;
    private boolean asked;
    private boolean stopped;
    private int differencesInARow;
    private int unaskedInARow;
    private int callsSinceCheck = CHECK_INTERVAL;

    // Main thread, right before createState, with the region workers idle. True if values were
    // prepared; then finish() must follow createState, also when it throws.
    public boolean prepare(ServerLevel level) {
        if (this.stopped) {
            return false;
        }
        collect(level);
        int tasks = Math.min(RegionWorkers.poolSize(), this.count / Math.max(1, minPerTask));
        if (tasks < 2 || !lookUpOnWorkers(level.environmentAttributes(), tasks)) {
            clear();
            return false;
        }
        this.cursor = 0;
        this.asked = false;
        this.differed = false;
        this.checking = checkEveryCall || ++this.callsSinceCheck >= CHECK_INTERVAL;
        if (this.checking) {
            this.callsSinceCheck = 0;
        }
        current = this;
        currentThread = Thread.currentThread();
        return true;
    }

    // Vanilla's filter in createState: persistent mobs and MISC entities are not counted.
    private void collect(ServerLevel level) {
        this.count = 0;
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof Mob mob
                && (mob.isPersistenceRequired() || mob.requiresCustomPersistence())) {
                continue;
            }
            if (entity.getType().getCategory() == MobCategory.MISC) {
                continue;
            }
            add(entity, entity.blockPosition());
        }
    }

    private void add(Entity entity, BlockPos pos) {
        if (this.count == this.entities.length) {
            int size = this.count * 2;
            this.entities = Arrays.copyOf(this.entities, size);
            this.positions = Arrays.copyOf(this.positions, size);
            this.values = Arrays.copyOf(this.values, size);
        }
        this.entities[this.count] = entity;
        this.positions[this.count] = pos;
        this.count++;
    }

    private boolean lookUpOnWorkers(EnvironmentAttributeSystem attributes, int tasks) {
        List<Runnable> work = new ArrayList<>(tasks);
        int step = (this.count + tasks - 1) / tasks;
        for (int from = 0; from < this.count; from += step) {
            int start = from;
            int end = Math.min(this.count, from + step);
            work.add(() -> lookUp(attributes, start, end));
        }
        try {
            RegionWorkers.runAllAndWait(work);
            return true;
        } catch (RuntimeException failure) {
            VirtualMachineError fatal = RegionWorkers.fatalError(failure);
            if (fatal != null) {
                throw fatal;
            }
            LOGGER.debug("tessellate: preparing the spawn-state lookups failed; vanilla asks", failure);
            return false;
        }
    }

    // On a worker. A value that cannot be looked up stays empty and is asked of vanilla.
    private void lookUp(EnvironmentAttributeSystem attributes, int start, int end) {
        for (int i = start; i < end; i++) {
            try {
                this.values[i] = attributes.getValue(EnvironmentAttributes.NATURAL_MOB_SPAWNS,
                    this.positions[i]);
            } catch (VirtualMachineError error) {
                throw error;
            } catch (Throwable ignored) {
                this.values[i] = null;
            }
        }
    }

    // Called from createState's per-entity lookup; vanilla is the original lookup.
    public static Object valueFor(Entity entity, BlockPos pos, Supplier<Object> vanilla) {
        SpawnStatePrefetch prefetch = current;
        if (prefetch == null || currentThread != Thread.currentThread()) {
            return vanilla.get();
        }
        return prefetch.take(entity, pos, vanilla);
    }

    private Object take(Entity entity, BlockPos pos, Supplier<Object> vanilla) {
        this.asked = true;
        int found = find(entity);
        MobSpawnSettings value = found < 0 ? null : this.values[found];
        if (value == null || !this.positions[found].equals(pos)) {
            ASKED_OF_VANILLA.incrementAndGet();
            return vanilla.get();
        }
        this.cursor = found + 1;
        if (this.checking) {
            Object reference = vanilla.get();
            if (!sameCost(value, reference, entity)) {
                this.differed = true;
            }
            return reference;
        }
        USED.incrementAndGet();
        return value;
    }

    // createState goes through the entities in the order they were collected, so the entity is
    // usually at the cursor; one whose chunk createState skips moves the cursor on.
    private int find(Entity entity) {
        for (int i = this.cursor; i < this.count; i++) {
            if (this.entities[i] == entity) {
                return i;
            }
        }
        return -1;
    }

    private static boolean sameCost(MobSpawnSettings value, Object reference, Entity entity) {
        if (value == reference) {
            return true;
        }
        if (!(reference instanceof MobSpawnSettings settings)) {
            return false;
        }
        return Objects.equals(value.getMobSpawnCost(entity.getType()),
            settings.getMobSpawnCost(entity.getType()));
    }

    // Main thread, after createState returned or threw.
    public void finish() {
        current = null;
        currentThread = null;
        PREPARED.incrementAndGet();
        if (this.checking) {
            CHECKED.incrementAndGet();
            this.differencesInARow = this.differed ? this.differencesInARow + 1 : 0;
            if (this.differed) {
                DIFFERENCES.incrementAndGet();
                this.callsSinceCheck = CHECK_INTERVAL;
            }
        }
        this.unaskedInARow = this.asked ? 0 : this.unaskedInARow + 1;
        if (this.differencesInARow >= STRIKES_TO_STOP) {
            stop("differed from vanilla's");
        } else if (this.unaskedInARow >= STRIKES_TO_STOP) {
            stop("were never asked for by createState (another mod probably replaces it)");
        }
        clear();
    }

    private void stop(String why) {
        this.stopped = true;
        STOPPED.incrementAndGet();
        LOGGER.warn("tessellate: the spawn-state lookups prepared on the region workers {} {} calls "
            + "in a row; this level asks vanilla for them from now on", why, STRIKES_TO_STOP);
    }

    private void clear() {
        Arrays.fill(this.entities, 0, this.count, null);
        Arrays.fill(this.positions, 0, this.count, null);
        Arrays.fill(this.values, 0, this.count, null);
        this.count = 0;
    }

    public static long prepared() {
        return PREPARED.get();
    }

    public static long used() {
        return USED.get();
    }

    public static long askedOfVanilla() {
        return ASKED_OF_VANILLA.get();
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
