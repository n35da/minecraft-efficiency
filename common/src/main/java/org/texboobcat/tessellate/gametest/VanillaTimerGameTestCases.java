package org.texboobcat.tessellate.gametest;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.gametest.framework.GameTestHelper;
import org.texboobcat.tessellate.region.PhaseStats;
import org.texboobcat.tessellate.region.TurnWalk;

// mt.37: the timers around vanilla's own main-thread steps are applied with require = 0, so a
// loader that moved a call would silently lose them. This shows they run on both loaders.
public final class VanillaTimerGameTestCases {

    private static final List<PhaseStats.Phase> TIMED = List.of(
        PhaseStats.Phase.NETWORK, PhaseStats.Phase.PLAYER_LIST, PhaseStats.Phase.FUNCTIONS,
        PhaseStats.Phase.CHUNK_TICKETS, PhaseStats.Phase.CHUNK_MAP,
        PhaseStats.Phase.ENTITY_SECTIONS);

    private VanillaTimerGameTestCases() {
    }

    public static void vanillaStepTimersRun(GameTestHelper helper) {
        Map<PhaseStats.Phase, Long> before = new EnumMap<>(PhaseStats.Phase.class);
        for (PhaseStats.Phase phase : TIMED) {
            before.put(phase, PhaseStats.snapshot(phase).mainCalls());
        }
        long walks = TurnWalk.walks();
        helper.succeedWhen(() -> {
            helper.assertTrue(TurnWalk.walks() > walks,
                "vanilla's search for changed chunks did not go through TurnWalk");
            for (PhaseStats.Phase phase : TIMED) {
                helper.assertTrue(PhaseStats.snapshot(phase).mainCalls() > before.get(phase),
                    "the " + phase.label() + " timer never ran on the main thread");
            }
        });
    }
}
