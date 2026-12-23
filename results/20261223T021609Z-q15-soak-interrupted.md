# q15, command 2: soak on mt.17, interrupted

The 90-minute soak did not finish, because the test PC went down. **This is not a result for mt.17**, and nothing points to the mod as the cause. The same command was started again at 02:51 UTC on 2026-12-23. q16 follows it.

- The run started at 02:10:53 UTC. Its last log line is from 02:16:09, about five minutes in.
- Windows recorded an unclean shutdown at about 02:35 UTC, with a crash rather than a normal restart. The server's log stops about 19 minutes earlier. I do not know what happened in between.
- Up to the last line there was no crash report, stall dump, race, serial fallback or worker error, and ticking was parallel. The last tick reports were normal in form, then the log simply ends.

## One thing to watch in the new run

The 17 tick samples from this fragment (02:13:48 to 02:16:05) average **36.1 ms**, between 31.5 and 42.4. At the same point in the q13 soak on mt.16, samples were 20 to 23 ms. Garbage collection counts and heap sizes per minute were almost the same in both runs, so the server was doing similar work, only more slowly.

I cannot say yet whether that is mt.17 or a PC that was already in trouble. The hazards run finished normally just before, at 11.45 ms. The new run records the PC's total CPU load every 30 seconds, to help tell the two apart.
