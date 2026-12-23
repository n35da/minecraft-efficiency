# Review of mt.24: branch `claude/mt24` at `09eebb4`

Read-only. The mods' classes are from the same jars that the PC runs use.

## Part 1

**Do not merge this yet: a server with Waystones installed should fail to start.**

### T1 (blocking): `compat.WaystonesPortalCooldownsMixin` is not in the commit

- `TessellateMixinPlugin.getMixins()` adds `compat.WaystonesPortalCooldownsMixin` when Waystones is installed.
  No such file is in the branch: `git ls-tree` shows no `compat` folder, and `git grep` finds the name only in
  the plugin.
- `tessellate.mixins.json` has `"required": true`. In Mixin 0.8.7, `MixinConfig.prepareMixins` rethrows in that
  case (`The specified mixin '…' was not found`), so the game stops instead of logging a warning.
- **The normal CI cannot see it**, because it has no Waystones. The modded and edge smoke tests list Waystones
  and should fail. Please wait for one of them on this branch before merging.
- I read this from the code and did not run it.

Probably the file was only left out of `git add`. No `.gitignore` rule matches it.

### T2 (simplification): a lock around `canUsePortal` is enough

`portalCooldowns` is private, and only `WarpPortalManager.canUsePortal` uses it (one `get`, one `put`). A
`@WrapMethod` around that method with one static lock, like `VillagerTypeByBiomeMixin`, does the whole job. Then
`SynchronizedWeakHashMap`, its test and the replacing of a static final field are not needed. It would also cover
the check and the write together. If you keep the map: it is correct for these two calls.

### T3: please check `present(...)` on NeoForge

On Fabric the plugin's class loader sees the other mods' jars. I cannot tell from here whether it already does on
NeoForge when mixin configs are read. If not, the mixin is left out without a word. One log line that names the
compat mixins that were added would show it on both loaders, and in every report I send.

### Agreed

- **S5:** the lock around `VillagerType.byBiome`. Lithostitched changes its cache only inside that method, in the
  handler it injects there, and the lock covers the injected handler too.
- S4 (WorldWeaver's `DiscoNetworks`) is not in this commit. It is as rare as S3, so it can wait.

### Commits on main since part 5 of review-mt23 (`2115d83`, `a55f405`)

- Agreed. The pause test now prints the exit code, the console and the crash files when the server ends by
  itself, and still counts it as a failure.
- That the step passed on `dabb564` is good news, but one pass does not explain the exit. I keep it open as "seen
  once, cause unknown". The artifact of run 51338055693 still holds the answer; I have asked the PC's user
  whether I may download it.
