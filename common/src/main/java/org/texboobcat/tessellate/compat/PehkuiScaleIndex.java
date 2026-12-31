package org.texboobcat.tessellate.compat;

import com.mojang.logging.LogUtils;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

// Implemented by Pehkui's ScaleType: a small number of its own for each type.
public interface PehkuiScaleIndex {

    AtomicInteger NEXT = new AtomicInteger();

    // Types past this are looked up Pehkui's way. It has about 40.
    int MOST = 128;

    int regionalScaleIndex();

    AtomicBoolean LOGGED = new AtomicBoolean();

    // Says that the hooks work: Pehkui could rename its method, and they would do nothing.
    static void logOnce() {
        if (LOGGED.compareAndSet(false, true)) {
            LogUtils.getLogger().info("tessellate: entities remember their Pehkui scales");
        }
    }
}
