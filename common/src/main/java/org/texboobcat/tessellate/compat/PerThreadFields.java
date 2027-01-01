package org.texboobcat.tessellate.compat;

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

// Mods note in static fields what is going on right now. Open Parties and Claims notes who is
// dying, whose loot drops and which projectile hits; Porting Lib which mob is about to spawn and
// which enchantment is asked about; Spelunkery which way a fluid flows. They set one before the
// event and read it during the event. Two regions would read each other's notes, so every read
// and write of such a field goes through here and each thread has its own.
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

    // Fields of other types are left alone.
    private static final Map<Integer, String> KINDS =
        Map.of(Type.INT, "Int", Type.BOOLEAN, "Boolean", Type.DOUBLE, "Double", Type.OBJECT, "");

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

    public static double getDouble(String field) {
        return get(field) instanceof Double value ? value : 0;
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

    public static void setDouble(double value, String field) {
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

    public static void firstDouble(double value, String field) {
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

    // The same for a class of the game into which mods put notes. Its own static fields are final.
    public static int rewriteNotesIn(ClassNode node) {
        return rewrite(node, List.of(node.name));
    }

    static int rewrite(ClassNode node, List<String> owners) {
        List<String> constants = constants(node, owners);
        int uses = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                // No object of these classes exists, so each use is of a static field.
                if (insn instanceof FieldInsnNode use && owners.contains(use.owner)
                        && !constants.contains(use.name) && change(node, method, use)) {
                    uses++;
                }
            }
        }
        return uses;
    }

    // No class writes to another's final field, so only the owner's own list matters.
    private static List<String> constants(ClassNode node, List<String> owners) {
        return !owners.contains(node.name) ? List.of()
            : node.fields.stream().filter(field -> (field.access & Opcodes.ACC_FINAL) != 0)
                .map(field -> field.name).toList();
    }

    private static boolean change(ClassNode node, MethodNode method, FieldInsnNode use) {
        String kind = KINDS.get(Type.getType(use.desc).getSort());
        if (kind == null || use.name.startsWith(CREATE)) {
            return false;
        }
        boolean flag = use.name.contains("USABLE");
        boolean starting = method.name.equals("<clinit>") && node.name.equals(use.owner);
        if (use.getOpcode() == Opcodes.GETSTATIC) {
            return !flag && changeRead(method, use, kind);
        }
        if (flag) {
            return !starting && keepForMainThread(method, use);
        }
        return changeWrite(method, use, (starting ? "first" : "set") + kind);
    }

    private static boolean changeRead(MethodNode method, FieldInsnNode read, String kind) {
        InsnList code = new InsnList();
        code.add(new LdcInsnNode(read.owner + "." + read.name));
        code.add(call("get" + kind, "(Ljava/lang/String;)" + passedAs(read)));
        if (kind.isEmpty()) {
            code.add(new TypeInsnNode(Opcodes.CHECKCAST,
                Type.getType(read.desc).getInternalName()));
        }
        method.instructions.insertBefore(read, code);
        method.instructions.remove(read);
        return true;
    }

    private static boolean changeWrite(MethodNode method, FieldInsnNode write, String setter) {
        InsnList code = new InsnList();
        code.add(new LdcInsnNode(write.owner + "." + write.name));
        code.add(call(setter, "(" + passedAs(write) + "Ljava/lang/String;)V"));
        method.instructions.insertBefore(write, code);
        method.instructions.remove(write);
        method.maxStack += 1;
        return true;
    }

    private static String passedAs(FieldInsnNode use) {
        return use.desc.startsWith("L") ? "Ljava/lang/Object;" : use.desc;
    }

    private static boolean keepForMainThread(MethodNode method, FieldInsnNode write) {
        InsnList code = new InsnList();
        code.add(new FieldInsnNode(Opcodes.GETSTATIC, write.owner, write.name, write.desc));
        code.add(call("ofMainThread", "(" + write.desc + write.desc + ")" + write.desc));
        method.instructions.insertBefore(write, code);
        method.maxStack += 1;
        return true;
    }

    private static MethodInsnNode call(String name, String desc) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC,
            "org/texboobcat/tessellate/compat/PerThreadFields", name, desc, false);
    }
}
