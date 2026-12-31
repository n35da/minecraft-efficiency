package org.texboobcat.tessellate.diag;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.lang.management.ManagementFactory;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Names two Java options once at start-up when the server lacks them on a Java that needs them.
 *
 * <p>Before Java 22 the G1 collector may not run while native code (chunk compression, for one)
 * holds the heap, and an allocation that has waited for it twice fails with "OutOfMemoryError: Java
 * heap space" although there is room (JDK-8192647). A stopping server with tens of thousands of
 * loaded chunks copies light maps of over 2 MB again and again, so it can happen there. The light
 * task then dies, and the stop waits for it for ever, before the world is saved. The options make
 * such arrays ordinary allocations and let Java keep trying.
 */
public final class JavaOptionsHint {
    private static final Logger LOGGER = LoggerFactory.getLogger("Tessellate");

    // G1 lets native code pin its regions from this version on, so nothing waits any more.
    static final int FIXED_IN_JAVA = 22;
    static final long REGION_SIZE = 8L << 20;
    static final long RETRIES = 100;

    private JavaOptionsHint() {
    }

    public static void log() {
        try {
            HotSpotDiagnosticMXBean vm =
                ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
            if (vm == null || !Boolean.parseBoolean(option(vm, "UseG1GC", "false"))) {
                return;
            }
            // The retry count is a diagnostic option: Java does not show it unless those are on.
            hint(Runtime.version().feature(), Long.parseLong(option(vm, "G1HeapRegionSize", "0")),
                Long.parseLong(option(vm, "GCLockerRetryAllocationCount", "2")))
                .ifPresent(LOGGER::warn);
        } catch (RuntimeException | LinkageError notHotSpot) {
            LOGGER.debug("tessellate: Java's options could not be read", notHotSpot);
        }
    }

    private static String option(HotSpotDiagnosticMXBean vm, String name, String otherwise) {
        try {
            return vm.getVMOption(name).getValue();
        } catch (IllegalArgumentException unknownOrLocked) {
            return otherwise;
        }
    }

    static Optional<String> hint(int java, long regionSize, long retries) {
        if (java >= FIXED_IN_JAVA || regionSize >= REGION_SIZE && retries >= RETRIES) {
            return Optional.empty();
        }
        return Optional.of("tessellate: Java " + java + " can report a false OutOfMemoryError while a "
            + "large world saves, and the server then never finishes stopping. Add these options "
            + "before -jar: -XX:+UnlockDiagnosticVMOptions -XX:GCLockerRetryAllocationCount="
            + RETRIES + " -XX:G1HeapRegionSize=8M");
    }
}
