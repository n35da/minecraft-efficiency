package org.texboobcat.tessellate.region;

import java.util.Collection;
import java.util.function.Consumer;

/**
 * Tells operators when an area stays slowed by the throttle, and when it is back to normal
 * speed (S11 change 3). Each takes ten seconds in the new state, so a region that flickers in and
 * out of the throttle says nothing. Main thread, once per level tick. No Minecraft types.
 */
public final class ThrottleNotices {

    static final long HOLD_NANOS = 10_000_000_000L;

    private ThrottleNotices() {
    }

    public static void update(Collection<Region> regions, String levelKey, long nowNanos,
                              Consumer<String> notice) {
        for (Region region : regions) {
            String message = region.throttleNotice(nowNanos, HOLD_NANOS, levelKey);
            if (message != null) {
                notice.accept(message);
            }
        }
    }

    static String speed(int divisor) {
        return switch (divisor) {
            case 2 -> "half";
            case 4 -> "a quarter of";
            default -> "1/" + divisor + " of";
        };
    }
}
