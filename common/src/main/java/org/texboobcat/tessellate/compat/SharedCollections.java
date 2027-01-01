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

// Mods keep plain maps and lists in static fields and change them while things tick, which is safe
// on one thread. Here two regions can change one at once: q58 caught Repurposed Structures' loot
// map at it. For the fields named below the collection is wrapped in the JDK's synchronized one
// where the mod creates it, so each call on it is whole and nothing else changes. A name with
// brackets is a method that looks something up and makes it when it is missing, which only one
// thread at a time may do: it becomes synchronized. A field of the very type HashMap, WeakHashMap
// or ArrayDeque gets one of our own collections in place of the mod's, which is still empty then.
// A name with a star is a method that makes the collections kept inside such a map: it makes
// concurrent ones, which may also be walked while another region changes them. A field with a plus
// holds such a concurrent one itself.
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
        "com.simibubi.create.content.kinetics.belt.BeltHelper", List.of("uprightCache"),
        "com.simibubi.create.content.kinetics.belt.BeltShapes", List.of("cache"),
        "com.simibubi.create.content.logistics.chute.ChuteShapes",
            List.of("cache", "collisionCache"),
        // What backpacks and shulker boxes hold: saved to disk too.
        "net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackStorage",
            List.of("backpackContents", "accessLogRecords", "updatedBackpackSettingsFlags"),
        "net.p3pp3rf1y.sophisticatedstorage.block.ItemContentsStorage", List.of("storageContents"),
        "net.p3pp3rf1y.sophisticatedcore.upgrades.jukebox.ServerStorageSoundHandler",
            List.of("lastWorldCheck", "worldStorageSoundKeepAlive", "putKeepAliveInfo*"),
        // What is made when it is first asked for, in an object that all storages share: settings,
        // and the stand-in for a storage that is not there yet.
        "net.p3pp3rf1y.sophisticatedcore.util.RecipeHelper$RecipeCache",
            List.of("compactingResults", "uncompactingResults"),
        "net.p3pp3rf1y.sophisticatedcore.upgrades.UpgradeHandler",
            List.of("initializeWrappers()", "initializeTypeWrappers()"),
        "net.p3pp3rf1y.sophisticatedcore.upgrades.UpgradeHandler$Accessor",
            List.of("getWrappersThatImplement()", "getWrappersThatImplementFromMainStorage()",
                "clearCache()"),
        "net.p3pp3rf1y.sophisticatedcore.util.NoopStorageWrapper",
            List.of("getInventoryHandler()", "getUpgradeHandler()",
                "getRenderInfo()", "getSettingsHandler()"),
        "net.p3pp3rf1y.sophisticatedcore.Config$Common$EnabledItems",
            List.of("isItemEnabled()"),
        "net.p3pp3rf1y.sophisticatedbackpacks.Config$Server$DisallowedItems",
            List.of("isItemDisallowed()"),
        "net.p3pp3rf1y.sophisticatedbackpacks.Config$Server$NoInteractionBlocks",
            List.of("isBlockInteractionDisallowed()"),
        "net.p3pp3rf1y.sophisticatedbackpacks.Config$Server$NoConnectionBlocks",
            List.of("isBlockConnectionDisallowed()"),
        "net.p3pp3rf1y.sophisticatedbackpacks.Config$Server$EntityBackpackAdditionsConfig",
            List.of("getLootTableName()", "canWearBackpack()"),
        "net.p3pp3rf1y.sophisticatedbackpacks.Config$Server$MaxUgradesPerStorageConfig",
            List.of("getMaxUpgradesPerStorage()", "getMaxUpgradesInGroupPerStorage()",
                "clearCache()"),
        "net.p3pp3rf1y.sophisticatedbackpacks.common.EntityBackpackAdditionHandler",
            List.of("getMusicDiscs()"),
        "net.p3pp3rf1y.sophisticatedbackpacks.backpack.BackpackAccessLogger",
            List.of("playerLogCache"),
        "net.p3pp3rf1y.sophisticatedstorage.Config$Server$ShulkerBoxDisallowedItems",
            List.of("isItemDisallowed()"),
        "net.p3pp3rf1y.sophisticatedstorage.Config$Server$MaxUgradesPerStorageConfig",
            List.of("getMaxUpgradesPerStorage()", "getMaxUpgradesInGroupPerStorage()",
                "clearCache()"),
        "xaero.pac.common.server.claims.protection.ChunkProtection",
            List.of("cantPickupItemsInTickCache", "cantPickupXPInTickCache", "fullPasses"),
        "xaero.pac.common.server.claims.protection.cache.TickCachedPlayerGroupCheck",
            List.of("checkGroup()", "onServerTick()"),
        "xaero.pac.common.server.player.config.PlayerConfigManager",
            List.of("configs", "getConfig()"),
        "xaero.pac.common.claims.player.PlayerClaimInfoManager", List.of("getInfo()"),
        "xaero.pac.common.claims.ClaimsManager", List.of("dimensions", "ensureDimension()"),
        // One for each dimension or for the server, most of them saved with the world. Found with
        // --kept: blocks, creatures and deaths in every region change them.
        "rzk.wirelessredstone.ether.RedstoneEther",
            List.of("getChannel()", "getOrCreateChannel()", "addTransmitter()", "addRemote()",
                "addReceiver()", "removeTransmitter()", "removeRemote()", "removeReceiver()",
                "isFrequencyActive()", "method_75()"),
        "eu.pb4.graves.grave.GraveManager",
            List.of("add()", "remove()", "method_75()", "getByUuid()", "getId()",
                "getByLocation()", "moveToLocation()", "requestId()"),
        "net.rasanovum.viaromana.path.PathGraph",
            List.of("getOrCreateNode()", "createConnectedPath()", "createOrUpdatePseudoNetwork()",
                "deserialize()", "serialize()", "discoverAndCacheNetwork()",
                "findNetworksForChunk()", "getCachedTeleportDestinationsFor()", "getNearestNode()",
                "getNetwork()", "getNetworkCache()", "getNetworkCacheForNode()", "getNodeAt()",
                "getNodeBySignPos()", "getNodesAsInfo()", "getOrComputeFoWCache()",
                "invalidateNetworksContaining()", "linkSignToNode()", "processDirtyNodes()",
                "queryNearby()", "rebuildIndices()", "refreshNetworkDestinations()",
                "removeAllNodes()", "removeBranch()", "removeNode()",
                "removeNodeWithoutNeighborUpdates()", "removeSignLink()"),
        "net.cozystudios.cozystudioscore.world.TranquilLanternState", List.of("lanterns+"),
        "net.arcana.friendsforlife.petdatabase.PetTracker", List.of("tracked+", "recreated+"),
        "net.arcana.friendsforlife.petdatabase.OcarinaRegistry", List.of("ocarinaToPet+"),
        "net.arcana.friendsforlife.homeblock.HomeBlock", List.of("playerHomes+"),
        "net.conczin.immersive_furniture.data.ServerFurnitureRegistry",
            List.of("increase()", "registerIdentifier()"),
        "net.conczin.immersive_furniture.data.ServerFurnitureRegistry$FurnitureRegistrySavedData",
            List.of("usageCount+"),
        "net.zestyblaze.lootr.data.AdvancementData", List.of("data+"),
        "net.zestyblaze.lootr.data.ChestData", List.of("inventories+"),
        "net.zestyblaze.lootr.data.TickingData",
            List.of("isComplete()", "getValue()", "setValue()", "remove()", "tick()",
                "method_75()"),
        "net.sereneshrubbery.data.BreedingTimerState", List.of("breedingTimers+"),
        "xaero.common.server.MinecraftServerData", List.of("levelProperties+"),
        "xaero.map.server.MinecraftServerData", List.of("levelProperties+"),
        "xaero.lib.common.player.ServerPlayerData", List.of("configChannelDataMap+"),
        // One for each dimension. Every player that moves changes it, and a mixed-up table throws
        // when the server stops, before the worlds are saved.
        "com.blackgear.vanillabackport.common.api.modules.waypoints.ServerWaypointManager",
            List.of("trackWaypoint()", "updateWaypoint()", "untrackWaypoint()", "addPlayer()",
                "updatePlayer()", "removePlayer()", "breakAllConnections()",
                "remakeConnections()"),
        "net.jmb19905.niftycarts.util.NiftyWorld", List.of("pulling"),
        "net.astralya.hexalia.block.entity.custom.WindsongBlockEntity",
            List.of("DETACHED_BARRIERS"),
        "net.astralya.hexalia.event.SagePendantEvents", List.of("ACTIVE_RELEASES"),
        "net.astralya.hexalia.gameplay.mutation.MutationProcess", List.of("ACTIVE"),
        "net.astralya.hexalia.gameplay.censer.CenserEffectHandler",
            List.of("ACTIVE_EFFECTS", "SPATIAL_CACHE", "WITHERING_CALM_CACHE", "putActive*",
                "trackTargetPrevention*", "onUndeadVeilStart*"),
        "icy.betterhorses.net.item.HearthlightBlock", List.of("lights", "hold*"),
        "net.trique.mythicupgrades.handler.NecoiumShareHandler",
            List.of("levelTickCache", "processedPerTick", "onTick*"),
        "net.mehvahdjukaar.moonlight.core.fake_player.FakeGenericPlayer",
            List.of("FAKE_PLAYERS", "get()"),
        "net.mehvahdjukaar.supplementaries.common.misc.songs.SongsManager",
            List.of("CURRENTLY_PAYING"),
        "net.cozystudios.cozystudioscore.world.TranquilLanternSpawnBlocker",
            List.of("ACTIVE_LANTERNS", "LANTERNS_BY_CHUNK", "indexAdd()", "indexRemove()"),
        "com.natamus.collective_common_fabric.events.CollectiveEvents",
            List.of("entitiesToSpawn", "entitiesToRide"),
        "com.natamus.collective_common_fabric.functions.SpawnEntityFunctions",
            List.of("spawnEntityOnNextTick()", "startRidingEntityOnNextTick()"),
        "net.emilsg.clutter.block.entity.SeatEntity", List.of("IS_OCCUPIED"),
        "net.emilsg.clutter.util.ModDamageSources", List.of("sourceMap"),
        "net.satisfy.wildernature.util.contract.ContractInProgress", List.of("progressPerPlayer"),
        "net.satisfy.beachparty.core.util.SandCastleManager",
            List.of("sandCastleChunks", "registerSandCastle*"),
        "net.satisfy.beachparty.core.util.BeachpartyUtil",
            List.of("CHAIRS", "addChairEntity()", "removeChairEntity()", "getChairEntity()",
                "getPreviousPlayerPosition()", "isOccupied()", "isPlayerSitting()"),
        "net.satisfy.farm_and_charm.core.util.GeneralUtil",
            List.of("CHAIRS", "addChairEntity()", "removeChairEntity()", "getChairEntity()",
                "getPreviousPlayerPosition()", "isOccupied()", "isPlayerSitting()"),
        "net.satisfy.meadow.core.util.GeneralUtil",
            List.of("CHAIRS", "addChairEntity()", "removeChairEntity()", "getChairEntity()",
                "getPreviousPlayerPosition()", "isOccupied()", "isPlayerSitting()"),
        "net.satisfy.vinery.core.util.GeneralUtil",
            List.of("CHAIRS", "addChairEntity()", "removeChairEntity()", "getChairEntity()",
                "getPreviousPlayerPosition()", "isOccupied()", "isPlayerSitting()"),
        "de.cristelknight.doapi.common.util.ChairUtil",
            List.of("CHAIRS", "addChairEntity()", "removeChairEntity()", "getChairEntity()",
                "getPreviousPlayerPosition()", "isOccupied()", "isPlayerSitting()"),
        "com.imjustseiyin.sit.SitUtil",
            List.of("OCCUPIED", "addSitEntity()", "removeSitEntity()", "getSitEntity()",
                "getPreviousPlayerPosition()", "isOccupied()"),
        "bl4ckscor3.mod.sit.SitUtil",
            List.of("OCCUPIED", "addSitEntity()", "removeSitEntity()", "getSitEntity()",
                "getPreviousPlayerPosition()", "isOccupied()", "isPlayerSitting()"),
        "com.illusivesoulworks.veinmining.common.veinmining.logic.BlockProcessor",
            List.of("checkedBlocks", "checkedPairs", "checkedTags"),
        "net.rasanovum.viaromana.speed.SpeedHandler", List.of("lastPathWalkPositions"),
        "eu.pb4.graves.GravesMod", List.of("DO_ON_NEXT_TICK"),
        "dev.emi.trinkets.api.SlotAttributes", List.of("CACHED_UUIDS"),
        "net.arcana.friendsforlife.TaskScheduler", List.of("TASKS")
    );

    private static final Map<String, String> WRAPPERS = Map.of(
        "Ljava/util/Map;", "synchronizedMap",
        "Ljava/util/Set;", "synchronizedSet",
        "Ljava/util/List;", "synchronizedList",
        "Ljava/util/Collection;", "synchronizedCollection");
    private static final String INT_MAP = "Lit/unimi/dsi/fastutil/ints/Int2ObjectMap;";

    private static final Map<String, String> REPLACEMENTS = Map.of(
        "Ljava/util/HashMap;", "org/texboobcat/tessellate/compat/SharedHashMap",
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
        node.fields.forEach(field -> {
            missing.remove(field.name);
            missing.remove(field.name + "+");
        });
        node.methods.forEach(method -> {
            missing.remove(method.name + "()");
            missing.remove(method.name + "*");
        });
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
            String maker = method.name.replaceFirst("^lambda\\$(.+)\\$\\d+$", "$1") + "*";
            if (names.contains(maker) && makeConcurrent(method)) {
                left.remove(maker);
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
            if (insn instanceof FieldInsnNode store && isStoreIn(node, store)) {
                if (names.contains(store.name) && guardStore(method, store)) {
                    left.remove(store.name);
                } else if (names.contains(store.name + "+") && storeConcurrent(method, store)) {
                    left.remove(store.name + "+");
                }
            }
        }
    }

    private static boolean isStoreIn(ClassNode node, FieldInsnNode insn) {
        return insn.owner.equals(node.name)
            && (insn.getOpcode() == Opcodes.PUTSTATIC || insn.getOpcode() == Opcodes.PUTFIELD);
    }

    // new HashMap() or new HashSet() that is stored as a Map or Set becomes the concurrent one.
    private static boolean storeConcurrent(MethodNode method, FieldInsnNode store) {
        String made = madeBefore(store);
        InsnList code;
        if ("java/util/HashMap".equals(made) && store.desc.equals("Ljava/util/Map;")) {
            code = newInstance(CONCURRENT_MAP);
        } else if ("java/util/HashSet".equals(made) && store.desc.equals("Ljava/util/Set;")) {
            code = newKeySet();
        } else {
            return false;
        }
        method.instructions.insertBefore(store, code);
        method.maxStack += 1;
        return true;
    }

    private static boolean guardStore(MethodNode method, FieldInsnNode store) {
        String wrapper = WRAPPERS.get(store.desc);
        if (wrapper != null) {
            method.instructions.insertBefore(store, new MethodInsnNode(Opcodes.INVOKESTATIC,
                "java/util/Collections", wrapper, "(" + store.desc + ")" + store.desc, false));
            return true;
        }
        if (store.desc.equals(INT_MAP)) {
            method.instructions.insertBefore(store, new MethodInsnNode(Opcodes.INVOKESTATIC,
                "it/unimi/dsi/fastutil/ints/Int2ObjectMaps", "synchronize",
                "(" + INT_MAP + ")" + INT_MAP, false));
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

    // new HashMap() and new HashSet(), where they go into a map or are returned as a Map, Set or
    // Object right away, so that nothing relies on their class.
    private static boolean makeConcurrent(MethodNode method) {
        boolean made = false;
        String returned = method.desc.substring(method.desc.indexOf(')') + 1);
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!(insn instanceof MethodInsnNode call) || !call.name.equals("<init>")
                    || !call.desc.equals("()V") || !isTaken(call, returned)) {
                continue;
            }
            if (call.owner.equals("java/util/HashSet")) {
                method.instructions.insert(call, newKeySet());
                made = true;
            } else if (call.owner.equals("java/util/HashMap")) {
                method.instructions.insert(call, newInstance(CONCURRENT_MAP));
                method.maxStack += 1;
                made = true;
            }
        }
        return made;
    }

    private static final String CONCURRENT_MAP = "java/util/concurrent/ConcurrentHashMap";

    private static boolean isTaken(AbstractInsnNode made, String returned) {
        AbstractInsnNode next = made.getNext();
        while (next != null && next.getOpcode() < 0) {
            next = next.getNext();
        }
        if (next instanceof MethodInsnNode call) {
            return call.owner.equals("java/util/Map") && call.name.equals("put");
        }
        return next != null && next.getOpcode() == Opcodes.ARETURN
            && List.of("Ljava/util/Map;", "Ljava/util/Set;", "Ljava/lang/Object;")
                .contains(returned);
    }

    // new T() is stored right away, so nobody can have put anything in it.
    private static boolean storesNewEmptyOne(FieldInsnNode store) {
        return store.desc.equals("L" + madeBefore(store) + ";");
    }

    // The class T of a new T() right before the instruction, or null.
    private static String madeBefore(FieldInsnNode store) {
        AbstractInsnNode before = store.getPrevious();
        while (before != null && before.getOpcode() < 0) {
            before = before.getPrevious();
        }
        return before instanceof MethodInsnNode made && made.name.equals("<init>")
            && made.desc.equals("()V") ? made.owner : null;
    }

    private static InsnList newKeySet() {
        InsnList code = new InsnList();
        code.add(new InsnNode(Opcodes.POP));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, CONCURRENT_MAP, "newKeySet",
            "()L" + CONCURRENT_MAP + "$KeySetView;", false));
        return code;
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
