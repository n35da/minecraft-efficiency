package org.texboobcat.tessellate.compat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.texboobcat.tessellate.region.RegionWorkers;

// Open Parties and Claims notes in static fields what is going on right now: who is dying, whose
// loot drops, which projectile hits. It sets one before the event and reads it during the event.
// Two regions would read each other's notes, so every read and write of such a field goes through
// here and each thread has its own.
//
// The fields named *_USABLE* turn a check off for good when a note was left over from an earlier
// tick. On a region worker that happens without a fault of the mod, when a tick that began there
// is done again on the main thread, so only the main thread may write those.
//
// Used while classes load, so it must not touch a class of the game.
public final class PerThreadFields {

    private static final String CORE = "xaero/pac/common/server/core/ServerCore";
    private static final String CORE_FABRIC = CORE + "Fabric";

    // The classes that keep such notes, and the classes of the game into which the mod puts code
    // that uses them (GameRules, ButtonBlock, EntityGetter). The mixins PerThreadFieldsMixin,
    // PerThreadFieldsGameMixin and PerThreadFieldsGetterMixin name them all.
    public static final List<String> OWNERS = List.of(
        "xaero.pac.common.server.core.ServerCore",
        "xaero.pac.common.server.core.ServerCoreFabric");

    // Notes about Create's machines, which all tick on the main thread; Create's own classes write
    // them too.
    private static final String CREATE = "CAPTURED_";

    private static final Map<String, Object> FIRST_VALUES =
        new ConcurrentHashMap<>();
    private static final ThreadLocal<Map<String, Object>> VALUES =
        ThreadLocal.withInitial(HashMap::new);

    private PerThreadFields() {
    }

    // ------------------------------------------------------------- called from the changed code

    public static Object get(String field) {
        Object value = VALUES.get().get(field);
        return value != null ? value : FIRST_VALUES.get(field);
    }

    public static int getInt(String field) {
        return get(field) instanceof Integer value ? value : 0;
    }

    public static boolean getBoolean(String field) {
        return get(field) instanceof Boolean value && value;
    }

    public static void set(Object value, String field) {
        if (value == null) {
            VALUES.get().remove(field);
        } else {
            VALUES.get().put(field, value);
        }
    }

    public static void setInt(int value, String field) {
        set(value, field);
    }

    public static void setBoolean(boolean value, String field) {
        set(value, field);
    }

    // For a thread that gave up on what it was doing, so that its notes are of no use.
    public static void forget() {
        VALUES.remove();
    }

    // What the class's own initializer stores is what every thread begins with.
    public static void first(Object value, String field) {
        if (value != null) {
            FIRST_VALUES.put(field, value);
        }
    }

    public static void firstInt(int value, String field) {
        first(value, field);
    }

    public static void firstBoolean(boolean value, String field) {
        first(value, field);
    }

    public static boolean ofMainThread(boolean value, boolean kept) {
        return RegionWorkers.isWorkerThread() ? kept : value;
    }

    public static int ofMainThread(int value, int kept) {
        return RegionWorkers.isWorkerThread() ? kept : value;
    }

    // ------------------------------------------------------------- changing a class as it loads

    // Changes every use of the fields in the class and returns how many there were.
    public static int rewrite(ClassNode node) {
        return rewrite(node, List.of(CORE, CORE_FABRIC));
    }

    static int rewrite(ClassNode node, List<String> owners) {
        // No class writes to another's final field, so only the owner's own list matters.
        List<String> constants = new ArrayList<>();
        if (owners.contains(node.name)) {
            node.fields.stream().filter(field -> (field.access & Opcodes.ACC_FINAL) != 0)
                .forEach(field -> constants.add(field.name));
        }
        int uses = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof FieldInsnNode use && owners.contains(use.owner)
                        && (use.getOpcode() == Opcodes.GETSTATIC
                            || use.getOpcode() == Opcodes.PUTSTATIC)
                        && !constants.contains(use.name) && !use.name.startsWith(CREATE)
                        && change(node, method, use)) {
                    uses++;
                }
            }
        }
        return uses;
    }

    private static boolean change(ClassNode node, MethodNode method, FieldInsnNode use) {
        int sort = Type.getType(use.desc).getSort();
        String kind = sort == Type.INT ? "Int" : sort == Type.BOOLEAN ? "Boolean" : "";
        if (kind.isEmpty() && sort != Type.OBJECT) {
            return false;
        }
        boolean starting = method.name.equals("<clinit>") && node.name.equals(use.owner);
        boolean read = use.getOpcode() == Opcodes.GETSTATIC;
        if (use.name.contains("USABLE")) {
            if (read || starting || kind.isEmpty()) {
                return false;
            }
            InsnList code = new InsnList();
            code.add(new FieldInsnNode(Opcodes.GETSTATIC, use.owner, use.name, use.desc));
            code.add(call("ofMainThread", "(" + use.desc + use.desc + ")" + use.desc));
            method.instructions.insertBefore(use, code);
            method.maxStack += 1;
            return true;
        }
        InsnList code = new InsnList();
        code.add(new LdcInsnNode(use.name));
        String type = kind.isEmpty() ? "Ljava/lang/Object;" : use.desc;
        if (read) {
            code.add(call("get" + kind, "(Ljava/lang/String;)" + type));
            if (kind.isEmpty()) {
                code.add(new TypeInsnNode(Opcodes.CHECKCAST,
                    Type.getType(use.desc).getInternalName()));
            }
        } else {
            code.add(call((starting ? "first" : "set") + kind, "(" + type + "Ljava/lang/String;)V"));
            method.maxStack += 1;
        }
        method.instructions.insertBefore(use, code);
        method.instructions.remove(use);
        return true;
    }

    private static MethodInsnNode call(String name, String desc) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC,
            "org/texboobcat/tessellate/compat/PerThreadFields", name, desc, false);
    }
}
