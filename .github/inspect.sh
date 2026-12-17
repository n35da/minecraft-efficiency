#!/usr/bin/env bash
set -u
MC=""
for j in $(find ~/.gradle .gradle common/.gradle -name '*.jar' 2>/dev/null); do
  if unzip -l "$j" 2>/dev/null | grep -q 'net/minecraft/server/level/ChunkMap.class'; then echo "JAR $j"; MC="$j"; fi
done
[ -n "$MC" ] || { echo "no jar"; exit 1; }
pick() { # class regex
  echo "=================== $1 (methods matching $2)"
  javap -p -c -cp "$MC" "$1" | awk -v re="$2" '
    /^  [a-zA-Z].*\(.*\).*;$/ || /^  [a-zA-Z].*\(.*\);$/ { show = ($0 ~ re) }
    /^  [a-zA-Z][^(]*;$/ { if ($0 ~ re) print; next }
    show { print }'
}
sig() { echo "=================== $1 (signatures)"; javap -p -cp "$MC" "$1"; }
sig net.minecraft.server.level.ChunkMap
pick net.minecraft.server.level.ChunkMap 'Unsaved|EagerlySave|saveChunksEagerly|unsaved|onChunkReadyToSend|markPosition|hasWork|protoChunkToFullChunk'
sig net.minecraft.world.level.chunk.ChunkAccess
pick net.minecraft.world.level.chunk.ChunkAccess 'nsaved|markUnsaved|tryMarkSaved|setUnsavedListener'
pick net.minecraft.world.level.chunk.LevelChunk 'nsaved|setBlockEntity|removeBlockEntity|setBlockState|addAndRegisterBlockEntity'
sig net.minecraft.server.level.ServerChunkCache
pick net.minecraft.server.level.ServerChunkCache 'blockChanged|onLightUpdate|chunkHoldersToBroadcast|broadcastChangedChunks|onSectionEmptinessChanged'
pick net.minecraft.server.level.ChunkHolder 'blockChanged|sectionLightChanged|broadcastChanges|hasChangesToBroadcast|changedBlocksPerSection|hasChangedSections'
pick net.minecraft.world.level.block.entity.BlockEntity 'setChanged'
pick net.minecraft.world.level.Level 'blockEntityChanged|markAndNotifyBlock|sendBlockUpdated'
pick net.minecraft.server.level.ServerLevel 'onBlockStateChange|blockEntityChanged|updatePOIOnBlockStateChange|sendBlockUpdated'
pick 'net.minecraft.world.level.block.entity.vault.VaultBlockEntity$Server' 'tick|setVaultState|cycleDisplay|unlock|tryInsertKey|updateClientState'
sig net.minecraft.world.level.chunk.storage.SectionStorage
pick net.minecraft.world.level.chunk.storage.SectionStorage 'setDirty|dirty|tick'
sig net.minecraft.server.level.ThreadedLevelLightEngine
pick net.minecraft.server.level.ThreadedLevelLightEngine 'checkBlock|addTask|updateSectionStatus|propagateLightSources'
sig net.minecraft.world.level.lighting.LevelLightEngine
