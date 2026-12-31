package org.texboobcat.tessellate.compat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

// Mods keep plain maps and lists in static fields and change them while things tick, which is
// safe on one thread. Here two regions can change one at once: q58 caught Repurposed Structures'
// loot map at it. For the fields named below the collection is wrapped in the JDK's synchronized
// one where the mod creates it, so each call on it is whole and nothing else changes. A name with
// brackets is a method that looks something up and makes it when it is missing, which only one
// thread at a time may do: it becomes synchronized. A field of the very type WeakHashMap or
// ArrayDeque gets one of our own collections in place of the mod's, which is still empty then.
//
// Used while classes load, so it must not touch a class of the game.
public final class SharedCollections {

    // Found by tools/ci/shared_maps.py in the Homestead pack. SharedCollectionsMixin has to name
    // the same classes.
    public static final Map<String, List<String>> GUARDED = table(
        "com.telepathicgrunt.repurposedstructures.misc.fabric.lootmanager."
            + "StructureModdedLootImporterApplier", List.of("REVERSED_TABLES"),
        "dev.onyxstudios.cca.internal.block.CardinalBlockInternals",
            List.of("entityContainerFactories", "getBeComponentFactory()"),
        "dev.onyxstudios.cca.internal.block.StaticBlockComponentPlugin",
            List.of("clientTicking", "serverTicking"),
        "dev.onyxstudios.cca.internal.entity.CardinalEntityInternals",
            List.of("entityContainerFactories", "getEntityFactory()"),
        "net.fabricmc.fabric.impl.content.registry.FlammableBlockRegistryImpl",
            List.of("REGISTRIES"),
        "squeek.appleskin.network.SyncHandler",
            List.of("lastSaturationLevels", "lastExhaustionLevels"),
        "com.railwayteam.railways.content.conductor.ConductorEntity",
            List.of("RECENTLY_DISMOUNTED_PLAYERS"),
        "com.natamus.collective.fabric.events.CollectiveFabricEvents",
            List.of("capturedDeathDrops", "livingEntitiesDroppingLoot"),
        "com.natamus.collective_common_fabric.data.BlockEntityData",
            List.of("cacheBlockEntity()", "uncacheBlockEntity()", "getCachedBlockEntities()",
                "removeLevelFromCache()"),
        // Saved to disk, so a lost entry would stay lost.
        "com.natamus.collective_common_fabric.features.PlayerPlacedBlocksFeature",
            List.of("loadedRegions", "brokenBlockPositions", "getRegion()", "onBlockBroken()",
                "saveChangedRegions()", "unloadUnusedRegions()"),
        "com.natamus.collective_common_fabric.objects.PlayerPlacedRegion", List.of("positions"),
        "nl.enjarai.showmeyourskin.util.CombatLogger",
            List.of("isInCombat()", "getFade()", "triggerCombat()"),
        "net.trique.mythicupgrades.MythicState",
            List.of("TOPAZ_PENDING_WAVES", "TOPAZ_TOOL_HIT_COUNTS"),
        "eu.pb4.graves.GravesMod", List.of("DO_ON_NEXT_TICK"),
        "dev.emi.trinkets.api.SlotAttributes", List.of("CACHED_UUIDS"),
        "net.arcana.friendsforlife.TaskScheduler", List.of("TASKS")
    );

    private static final Map<String, String> WRAPPERS = Map.of(
        "Ljava/util/Map;", "synchronizedMap",
        "Ljava/util/Set;", "synchronizedSet",
        "Ljava/util/List;", "synchronizedList",
        "Ljava/util/Collection;", "synchronizedCollection");

    private static final Map<String, String> REPLACEMENTS = Map.of(
        "Ljava/util/WeakHashMap;", "org/texboobcat/tessellate/compat/SharedWeakHashMap",
        "Ljava/util/ArrayDeque;", "org/texboobcat/tessellate/compat/PerThreadDeque");

    private SharedCollections() {
    }

    @SuppressWarnings("unchecked")
    private static Map<String, List<String>> table(Object... namesByClass) {
        Map<String, List<String>> table = new TreeMap<>();
        for (int i = 0; i < namesByClass.length; i += 2) {
            table.put((String) namesByClass[i], (List<String>) namesByClass[i + 1]);
        }
        return Collections.unmodifiableMap(table);
    }

    // Those of the names that this version of the mod does not have, so that they need no guard.
    public static List<String> missing(ClassNode node, List<String> names) {
        List<String> missing = new ArrayList<>(names);
        node.fields.forEach(field -> missing.remove(field.name));
        node.methods.forEach(method -> missing.remove(method.name + "()"));
        return missing;
    }

    // Guards the class. The names for which that was not possible come back: the mod's version may
    // keep them another way.
    public static List<String> guard(ClassNode node, List<String> names) {
        List<String> left = new ArrayList<>(names);
        for (MethodNode method : node.methods) {
            if (names.contains(method.name + "()")
                    && (method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) == 0) {
                method.access |= Opcodes.ACC_SYNCHRONIZED;
                left.remove(method.name + "()");
            }
            if (method.name.equals("<clinit>") || method.name.equals("<init>")) {
                guardStores(node, method, names, left);
            }
        }
        return left;
    }

    private static void guardStores(ClassNode node, MethodNode method, List<String> names,
            List<String> left) {
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof FieldInsnNode store && names.contains(store.name)
                    && (store.getOpcode() == Opcodes.PUTSTATIC
                        || store.getOpcode() == Opcodes.PUTFIELD)
                    && store.owner.equals(node.name) && guardStore(method, store)) {
                left.remove(store.name);
            }
        }
    }

    private static boolean guardStore(MethodNode method, FieldInsnNode store) {
        String wrapper = WRAPPERS.get(store.desc);
        if (wrapper != null) {
            method.instructions.insertBefore(store, new MethodInsnNode(Opcodes.INVOKESTATIC,
                "java/util/Collections", wrapper, "(" + store.desc + ")" + store.desc, false));
            return true;
        }
        String replacement = REPLACEMENTS.get(store.desc);
        if (replacement == null || !storesNewEmptyOne(store)) {
            return false;
        }
        method.instructions.insertBefore(store, newInstance(replacement));
        method.maxStack += 1;
        return true;
    }

    // new T() is stored right away, so nobody can have put anything in it.
    private static boolean storesNewEmptyOne(FieldInsnNode store) {
        AbstractInsnNode before = store.getPrevious();
        while (before != null && before.getOpcode() < 0) {
            before = before.getPrevious();
        }
        return before instanceof MethodInsnNode made && made.name.equals("<init>")
            && made.desc.equals("()V") && store.desc.equals("L" + made.owner + ";");
    }

    private static InsnList newInstance(String type) {
        InsnList code = new InsnList();
        code.add(new InsnNode(Opcodes.POP));
        code.add(new TypeInsnNode(Opcodes.NEW, type));
        code.add(new InsnNode(Opcodes.DUP));
        code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, type, "<init>", "()V", false));
        return code;
    }
}
