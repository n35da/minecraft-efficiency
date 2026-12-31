# q52: setup stopped with an error, entry skipped

The one-time setup for the 1.20.1 server stopped at about 03:58 local (08:58 UTC) with a network timeout while it downloaded the Homestead pack's mods. No server was started and no run was made. As the entry says, it was skipped after that; the setup was not tried again.

## Notes from the PC

- Scripts: worktree at `d59be1ee2f45348bae409a79b357b8d5a8b1ef66`, with the entry's command plus `--gh` for the local path of `gh`.
- `setup-error.txt` has the last lines of the output, with paths removed.
- Of the pack's 377 files, 202 are complete, 174 were not started, and one is cut short: `twigs-3.1.0-fabric.jar`, 2097152 of 2958651 bytes.
- **Before any second try:** `fetch()` in `tools/ci/pause_smoke.py` keeps any file that exists and is not empty. So running the setup again as it is would keep the incomplete `twigs` jar and use it. It also has no retry after a timeout and does not compare the size or hash with the pack's index.
- The folders `1201` and `repo-1201` were left as they are.
- All 377 files of the pack come from cdn.modrinth.com.
