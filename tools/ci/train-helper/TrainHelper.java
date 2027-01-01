import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.class_2165;
import net.minecraft.class_2338;
import net.minecraft.class_2561;
import net.minecraft.class_2586;
import net.minecraft.class_3222;
import net.minecraft.server.MinecraftServer;

/**
 * Only for homestead_edge.py: no command of Create's can assemble a train or drive one without a
 * player's screen. Reads train-helper.cmd in the server's folder ("assemble x y z", "drive",
 * "report", "as player command", "failstop") and answers on the console. A driven train turns round
 * whenever its track ends.
 * Compiled against the server's own (intermediary) class names.
 */
public class TrainHelper implements ModInitializer {
    private static final Path COMMAND = Path.of("train-helper.cmd");
    private static final double SPEED = 0.9;

    private static final class Drive {
        private int direction = 1;
        private int turns;
        private int sinceTurn;
    }

    private static final Map<UUID, Drive> DRIVES = new HashMap<>();
    private static boolean driving;
    private static int ticks;
    private static boolean failStop;

    @Override
    public void onInitialize() {
        ServerTickEvents.END_SERVER_TICK.register(TrainHelper::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (failStop) {
                throw new IllegalStateException("train-helper fails this stop on purpose");
            }
        });
    }

    private static void tick(MinecraftServer server) {
        try {
            if (++ticks % 5 == 0 && Files.exists(COMMAND)) {
                List<String> lines = Files.readAllLines(COMMAND);
                Files.delete(COMMAND);
                for (String line : lines) {
                    run(server, line.trim().split(" "));
                }
            }
            if (driving) {
                for (Object train : trains()) {
                    drive(train);
                }
            }
        } catch (IOException | ReflectiveOperationException e) {
            say("failed: " + e + (e instanceof InvocationTargetException ? " " + e.getCause() : ""));
            driving = false;
        }
    }

    private static void run(MinecraftServer server, String[] words)
            throws ReflectiveOperationException {
        switch (words[0]) {
            case "assemble" -> {
                class_2338 pos = new class_2338(Integer.parseInt(words[1]),
                        Integer.parseInt(words[2]), Integer.parseInt(words[3]));
                class_2586 station = server.method_30002().method_8321(pos);
                int before = trains().size();
                call(station, "assemble", new UUID(1, 2));
                Object problem = get(station, "lastException");
                say("assembled " + (trains().size() - before) + " " + pos + " problem "
                        + (problem == null ? "none" : get(problem, "component")));
            }
            case "drive" -> {
                driving = true;
                say("driving " + trains().size());
            }
            case "report" -> {
                for (Object train : trains()) {
                    report(train);
                }
                say("reported " + trains().size());
            }
            case "as" -> {
                // For commands that the console may not run, not even with "execute as".
                class_3222 player = server.method_3760().method_14566(words[1]);
                String command = String.join(" ", List.of(words).subList(2, words.length));
                server.method_3734().method_44252(player.method_5671().method_36321(new Answers()),
                        command);
                say("ran for " + words[1] + ": " + command);
            }
            case "failstop" -> {
                // What a faulty mod does: it throws when it hears that the server stops.
                failStop = true;
                say("will fail the stop");
            }
            default -> say("unknown " + words[0]);
        }
    }

    /** Shows on the console what a command tells its player. */
    private static final class Answers implements class_2165 {
        @Override
        public void method_43496(class_2561 text) {
            say("answer: " + text.getString());
        }

        @Override
        public boolean method_9200() {
            return true;
        }

        @Override
        public boolean method_9202() {
            return true;
        }

        @Override
        public boolean method_9201() {
            return false;
        }
    }

    private static void drive(Object train) throws ReflectiveOperationException {
        Drive drive = DRIVES.computeIfAbsent((UUID) get(train, "id"), id -> new Drive());
        drive.sinceTurn++;
        if (get(train, "currentStation") != null) {
            call(train, "leaveStation");
        }
        if (((Double) get(train, "speed")) == 0 && drive.sinceTurn > 40) {
            drive.direction = -drive.direction;
            drive.turns++;
            drive.sinceTurn = 0;
        }
        set(train, "speed", drive.direction * SPEED);
        set(train, "manualTick", true);
    }

    private static void report(Object train) throws ReflectiveOperationException {
        Object graph = get(train, "graph");
        Object carriage = ((List<?>) get(train, "carriages")).get(0);
        Object point = call(carriage, "getLeadingPoint");
        Drive drive = DRIVES.getOrDefault((UUID) get(train, "id"), new Drive());
        say("train " + get(train, "id") + " derailed " + get(train, "derailed")
                + " graph " + (graph != null) + " turns " + drive.turns
                + " waiting " + get(train, "carriageWaitingForChunks")
                + " at " + (graph == null ? "nowhere" : call(point, "getPosition", graph)));
    }

    private static List<Object> trains() throws ReflectiveOperationException {
        Object railways = Class.forName("com.simibubi.create.Create").getField("RAILWAYS").get(null);
        return new ArrayList<>(((Map<?, ?>) get(railways, "trains")).values());
    }

    private static Field field(Object o, String name) throws NoSuchFieldException {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getName().equals(name)) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Object get(Object o, String name) throws ReflectiveOperationException {
        return field(o, name).get(o);
    }

    private static void set(Object o, String name, Object value)
            throws ReflectiveOperationException {
        field(o, name).set(o, value);
    }

    private static Object call(Object o, String name, Object... args)
            throws ReflectiveOperationException {
        for (Method m : o.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                return m.invoke(o, args);
            }
        }
        throw new NoSuchMethodException(name);
    }

    private static void say(String text) {
        System.out.println("train-helper: " + text);
    }
}
