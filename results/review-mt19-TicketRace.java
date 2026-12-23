import java.util.*;
import java.util.concurrent.Executor;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.*;
import net.minecraft.world.level.*;

/** Vanilla classes only. Both threads are hand-driven queues, so the order is exact. */
public class TicketRace {
    static class Hand implements Executor {
        final ArrayDeque<Runnable> q = new ArrayDeque<>();
        public void execute(Runnable r) { q.add(r); }
        boolean drain() { boolean any = false; Runnable r; while ((r = q.poll()) != null) { r.run(); any = true; } return any; }
    }
    static class Manager extends DistanceManager {
        Manager(TicketStorage t, Executor bg, Executor main) { super(t, bg, main); }
        protected boolean isChunkToRemove(long p) { return false; }
        protected ChunkHolder getChunk(long p) { return null; }
        protected ChunkHolder updateChunkScheduling(long p, int l, ChunkHolder h, int o) { return null; }
        void view(int d) { updatePlayerTickets(d); }
    }
    static void trackerUpdate(DistanceManager m) throws Exception {
        var f = DistanceManager.class.getDeclaredField("playerTicketManager"); f.setAccessible(true);
        Object t = f.get(m); var r = t.getClass().getDeclaredMethod("runAllUpdates"); r.setAccessible(true); r.invoke(t);
    }
    static Object field(DistanceManager m, String n) throws Exception {
        var f = DistanceManager.class.getDeclaredField(n); f.setAccessible(true); return f.get(m);
    }
    /** Runs all queued work, freeing each throttle slot at once, as if every chunk loads instantly. */
    static void settle(Manager m, Hand bg, Hand main) throws Exception {
        var toRelease = (it.unimi.dsi.fastutil.longs.LongSet) field(m, "ticketsToRelease");
        var dispatcher = (ThrottlingChunkTaskDispatcher) field(m, "ticketDispatcher");
        boolean busy = true;
        while (busy) {
            busy = bg.drain() | main.drain();
            for (long p : toRelease.toLongArray()) { dispatcher.release(p, () -> { }, false); busy = true; }
            toRelease.clear();
        }
    }
    static String area(TicketStorage t, int cx) {
        int n = 0;
        for (int x = cx - 2; x <= cx + 2; x++) for (int z = -2; z <= 2; z++)
            if (t.getTicketDebugString(new ChunkPos(x, z).pack(), false).contains("player_loading")) n++;
        return n + " of 25 chunks around the player have a ticket, own chunk: "
            + t.getTicketDebugString(new ChunkPos(cx, 0).pack(), false);
    }

    static String run(boolean backgroundKeepsUp) throws Exception {
        Hand bg = new Hand(), main = new Hand();
        TicketStorage tickets = new TicketStorage();
        Manager m = new Manager(tickets, bg, main);
        m.view(2);
        SectionPos far = SectionPos.of(128, 0, 0), near = SectionPos.of(2000, 0, 0);
        long chunk = far.chunk().pack();
        m.addPlayer(far, null); trackerUpdate(m); settle(m, bg, main);
        String before = area(tickets, 128);
        m.removePlayer(far, null); m.addPlayer(near, null); trackerUpdate(m);   // leaves
        if (backgroundKeepsUp) settle(m, bg, main);
        m.removePlayer(near, null); m.addPlayer(far, null); trackerUpdate(m);   // returns
        settle(m, bg, main);
        for (int i = 0; i < 1000; i++) { trackerUpdate(m); settle(m, bg, main); }
        String after = area(tickets, 128) + "; throttle: " + m.getDebugStatus();
        m.removePlayer(far, null); m.addPlayer(SectionPos.of(129, 0, 0), null); trackerUpdate(m); settle(m, bg, main);
        return "before leaving: " + before + "\n  1000 updates after returning: " + after
            + "\n  after then walking one chunk: " + area(tickets, 129);
    }
    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        java.io.PrintStream out = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true);
        out.println("background thread keeps up:\n  " + run(true));
        out.println("background thread is one tick late:\n  " + run(false));
    }
}
