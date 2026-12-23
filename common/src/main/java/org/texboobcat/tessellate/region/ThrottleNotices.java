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
    // At most one notice per 30 seconds for the whole server, so regions that keep merging and
    // splitting while slowed cannot flood the chat (review-mt20 R3). A notice held back here is
    // sent on a later tick.
    static final long GAP_NANOS = 30_000_000_000L;
    private static long lastToldNanos = Long.MIN_VALUE / 2;

    private ThrottleNotices() {
    }

    public static void update(Collection<Region> regions, String levelKey, long nowNanos,
                              Consumer<String> notice) {
        for (Region region : regions) {
            if (region.throttleNoticeDue(nowNanos, HOLD_NANOS)
                    && nowNanos - lastToldNanos >= GAP_NANOS) {
                lastToldNanos = nowNanos;
                notice.accept(region.takeThrottleNotice(levelKey));
            }
        }
    }

    static void resetForTests() {
        lastToldNanos = Long.MIN_VALUE / 2;
    }

    static String speed(int divisor) {
        return switch (divisor) {
            case 2 -> "half";
            case 4 -> "a quarter of";
            default -> "1/" + divisor + " of";
        };
    }
}
