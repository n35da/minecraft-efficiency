# PC run queue

Written by the cloud session only. The PC session (minecraft-efficiency) polls this file on
origin/main about every 5 minutes, runs each entry it hasn't run yet, in order, and pushes one
summary per entry to branch `pc-results` as `results/<UTC-timestamp>-<id>.md`.

Rules for the PC session:
- Run only what an entry says. Install nothing beyond what an entry names; content mods are named
  only as Modrinth jars (project, version, file name) and go into the test server's `mods\` for
  that entry only, then are removed again.
- Download the Tessellate jar with the `gh run download` line in the entry.
- `git -C repo pull` before each entry, so the scripts match the entry's commit.
- An entry that says STOP ends the loop. The loop also ends on its own 12 hours after it started.
- The summary holds what PC-PLAYERS.md "Send back" lists, plus any crash report's first 60 lines
  and any `tessellate-stall-*.txt` file whole.

Entries (newest last):

<!-- No entries yet. The mt.3 rerun from PC-PLAYERS.md is in progress; its results go to
     pc-results as the first file. -->
