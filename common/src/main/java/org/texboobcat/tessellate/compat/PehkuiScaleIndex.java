package org.texboobcat.tessellate.compat;

import java.util.concurrent.atomic.AtomicInteger;

// Implemented by Pehkui's ScaleType: a small number of its own for each type.
public interface PehkuiScaleIndex {

    AtomicInteger NEXT = new AtomicInteger();

    // Types past this are looked up Pehkui's way. It has about 40.
    int MOST = 128;

    int regionalScaleIndex();
}
