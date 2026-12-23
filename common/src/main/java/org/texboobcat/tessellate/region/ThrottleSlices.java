package org.texboobcat.tessellate.region;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * Which entities of a throttled region tick on a given tick.
 *
 * A throttled region ticks a share of its entities each tick (see {@link Region#sliceOn}). A
 * player, and any vehicle that carries one, is never sliced: slowing them would show as lag
 * on the player's own screen, which is exactly what the throttle is there to avoid (S11).
 */
public final class ThrottleSlices {

    private ThrottleSlices() {
    }

    /** Whether this entity ticks on this tick. A slice below zero means the region is not throttled. */
    public static boolean ticks(Entity entity, int divisor, int slice) {
        return slice < 0 || Math.floorMod(entity.getId(), Math.max(1, divisor)) == slice
            || alwaysTicks(entity);
    }

    /** Players and anything carrying a player tick every tick, whatever the divisor. */
    public static boolean alwaysTicks(Entity entity) {
        if (entity instanceof Player) {
            return true;
        }
        if (!entity.isVehicle()) {
            return false;
        }
        for (Entity passenger : entity.getIndirectPassengers()) {
            if (passenger instanceof Player) {
                return true;
            }
        }
        return false;
    }
}
