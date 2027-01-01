# Port to Minecraft 1.20.1

The base is this fork at mt.40, taken back to the shape of upstream Tessellate 1.2.13 (Minecraft
1.21.1) and then to 1.20.1. Fabric only, Java 17.

Different from the 26.3 version:

- No NeoForge build and no client overlay; `/tessellate visualize` uses vanilla particles.
- Entity tracking runs at the end of `ServerChunkCache.tickChunks` in 1.20.1, so the regional chunk
  tick calls it itself.
- 1.20.1 asks every ticking chunk for changes to send each tick. The port keeps a set of changed
  chunks instead, as later versions of the game do.
- Random ticks, inhabited time and natural spawning all need a player within 128 blocks, as in
  vanilla 1.20.1.
- Portals: `Entity.changeDimension` is queued for the main thread.
- Commands and datapack functions started on a region worker run on the main thread after the
  region phase and return 0 to their caller.
- mt.42's wait for unloaded chunks uses its own ticket type (30 s, renewed on every ask).
- Not ported because 1.20.1 has nothing like them: the locator-bar and path-type-cache fixes, and
  the fixes for Waystones and WorldWeaver.
- The smoke tests in `tools/ci` use Carpet 1.4.112 for `/tick freeze`, `/tick step` and
  `/tick warp`, which 1.20.1 lacks. The mod asks Carpet whether the game is frozen.
- `mainThreadEntities` takes `modid:*` as well. `create:*` and `mca:*` are on the main thread by
  default, and so are the scheduled ticks of a mod named whole in `mainThreadBlockEntities`. A
  machine built on Create's classes counts as Create's, whichever add-on it comes from. A
  Create machine or rail that a region worker removes leaves its networks on the main thread.
- Neruina suspends a mob or block whose tick throws. The mod stops some ticks with an exception to
  rerun them on the main thread, so that exception is kept from Neruina and thrown again after it.
  A tick that fails on a region worker is kept from it too, because it is tried on the main thread.
- KubeJS runs all server scripts in one engine. Its event handlers run one at a time, whichever
  region calls them.
- `tools/players/setup_server.py` builds the 1.20.1 test servers (plain, and Homestead with Distant
  Horizons and MCA Reborn) that `players_bench.py` and `run_entry.py` use.
- Entity selectors ask for tags before anything else (`EntitySelectorParserMixin`). Datapacks run on
  the main thread, and in Homestead their selectors were the largest part of it.
- A selector that asks for a tag no entity has had since the start, or for a score in a range nobody has, ends
  at once (`EntitySelectorMixin`, `NonZeroScores`). Datapacks look for their bosses that way every tick.
- A selector for a tag of types, such as `@e[type=#skeletons]`, walks only the entities of those types
  (`TypesInTag`, `EntityLookupMixin`), as one for a single type already did.
- On Java 17 to 21 a large world's shutdown can fail with a false OutOfMemoryError (JDK-8192647).
  The log names the two Java options against it at start-up (`JavaOptionsHint`).
- The mob count looks up a mob's biome only for the types that have a spawn cost in some biome
  (`MobCountBiomes`).
- A stopping server answers other threads' requests for chunks at once (`StoppingRequests`), and once it
  has waited five seconds also those from before the stop (`MinecraftServerMixin`). Homestead's
  Adrenaline waits for terrain jobs in the stop, and one of Villages & Pillages' asks for a chunk.
- Vanilla looks at every loaded chunk every tick for changed ones to save. Above 1,024 chunks that
  search now takes eight ticks (`TurnWalk`); autosave and the save at a stop are unchanged.
- Block entities are sorted into regions when one is added or removed or a region changes, not every
  tick (`KeptGroups`); it compares itself with a fresh sorting every 200 ticks.
- A thread that decorates a new chunk and asks the level, not the view it was given, for that land
  waits for ever, and the server with it; vanilla does too. It is answered from the unfinished land
  (`LandInTheMaking`). A drowned on a zombie nautilus in an ocean ruin did it in Homestead.
- Pehkui looks up every scale of every entity each tick in a locked map. An entity remembers them
  in an array here (`PehkuiEntityMixin`), added only when Pehkui is installed.
- Mods keep plain maps in static fields and change them while things tick. The ones of Homestead's
  mods that a region reaches are guarded as their classes load (`SharedCollections`); the log says at
  start-up for each whether it worked. `tools/ci/shared_maps.py` finds candidates in a mods folder;
  with `--kept`, those that one object for a whole level or the server holds.
- A search for one entity type walks only that type's entities (`ConcurrentInt2ObjectMap.valuesOf`),
  and every walk over a level's entities has vanilla's order.
- "Detected setBlock in a far chunk" in Homestead's log is the pack's own: a jungle tree or a
  `spelunkery:large_lapis_vein` now and then reaches one block too far, and the game leaves that
  block out. The same land logs it without Tessellate as well.
- Lithium 0.11.4 says that it doesn't know `mixin.world.game_events.dispatch`, which the mod turns off for newer
  versions: 1.20.1's Lithium has no such change. Leave its `ai.nearby_entity_tracking` off, as it is by default:
  it keeps lists that several regions would change at once.
- `tools/ci/homestead_edge.py` plays five harder cases on the whole Homestead pack, without and with the mod:
  hard kills during saves with full backpacks, storage and Create blocks (`kills`), groups that meet and part
  (`groups`), players in three dimensions (`dims`), Create trains across region borders (`trains`), and MCA
  families across a restart (`families`).
- To other mods a region worker is the server's thread (`MinecraftServer.isSameThread`). Some tell the server's side
  from the client's by it: told "no", Sophisticated Backpacks put what a hopper brought into a throwaway copy, and it
  was gone after a restart. `tools/ci/thread_checks.py` lists the mods of a folder that ask. What a worker gives the
  server with `execute` still waits for the main thread.
- Open Parties and Claims notes what is going on in static fields (who dies, whose loot drops). `PerThreadFields` gives
  each thread its own as the class loads, also in the game's classes that the mod puts code into. It does the same for
  the notes that Porting Lib, Puzzles Lib and Spelunkery put into the game's own classes (`PerThreadNotesMixin`).
- Explosions in one level take turns (`ExplosionTurnsMixin`): Puzzles Lib keeps the one that is going on in the level.
- 1.20.1 writes saved data (raids, maps, backpacks, MCA's villages) over the old file, and a kill at that moment leaves
  half of it: in a test without Tessellate every backpack was empty after one. `WholeFiles` writes it beside the old
  file and then puts it in its place.
- A mod that throws when it hears that the server stops ends the stop before vanilla has saved anything.
  `MinecraftServerMixin` then saves players and worlds itself. `homestead_edge.py --case badstop` tests it.
- Not ported yet: `crowd_profile.py`.
