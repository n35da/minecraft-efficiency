#!/usr/bin/env node
// Mineflayer bot clients for the player-load benchmark (scenario `network`).
//
// Each bot logs in (offline mode), waits to be teleported by the benchmark, then walks around:
// it runs forward, sometimes sprints, turns to a new direction every few seconds and jumps when
// it walks into something. It counts what the server sends it, so runs with and without the
// mod can be compared on the network side too.
//
// Mineflayer speaks up to Minecraft 26.1, so the bots connect to ViaProxy, which translates to
// the 26.3 server.
//
// Usage:
//   node bots.js --host 127.0.0.1 --port 25568 --count 20 --version 26.1 \
//                --duration 180 --prefix bench_b --out bots.json

'use strict'

const fs = require('fs')
const mineflayer = require('mineflayer')

function parseArgs (argv) {
  const opts = {
    host: '127.0.0.1',
    port: 25568,
    count: 20,
    version: '26.1',
    duration: 180,
    prefix: 'bench_b',
    out: 'bots.json',
    stagger: 1500
  }
  for (let i = 2; i < argv.length; i += 2) {
    const key = argv[i].replace(/^--/, '')
    if (!(key in opts)) throw new Error(`unknown option --${key}`)
    opts[key] = typeof opts[key] === 'number' ? Number(argv[i + 1]) : argv[i + 1]
  }
  return opts
}

const opts = parseArgs(process.argv)
const started = Date.now()
const bots = []

// Packets that carry the load we care about. Names are Mineflayer's 26.1 names, since the bots
// see the translated stream from ViaProxy.
const WATCHED = [
  'map_chunk', 'unload_chunk', 'chunk_batch_start', 'chunk_batch_finished',
  'spawn_entity', 'entity_destroy', 'rel_entity_move', 'entity_move_look',
  'entity_look', 'entity_teleport', 'sync_entity_position', 'entity_velocity',
  'entity_metadata', 'entity_head_rotation', 'block_change', 'multi_block_change',
  'position', 'keep_alive'
]

function log (...args) {
  const t = ((Date.now() - started) / 1000).toFixed(1).padStart(6)
  console.log(`[${t}s]`, ...args)
}

function makeBot (index) {
  const name = `${opts.prefix}${index}`
  const stats = {
    name,
    connectStartedMs: Date.now() - started,
    loginMs: null,
    spawned: false,
    chunksLoaded: 0,
    chunksUnloaded: 0,
    entitiesSeen: 0,
    forcedMoves: 0,
    forcedMovesAfterSettle: 0,
    packets: {},
    pingSamples: [],
    kicked: null,
    error: null,
    endedMs: null,
    endReason: null
  }
  for (const n of WATCHED) stats.packets[n] = 0

  const bot = mineflayer.createBot({
    host: opts.host,
    port: opts.port,
    username: name,
    version: opts.version,
    auth: 'offline',
    checkTimeoutInterval: 60 * 1000,
    hideErrors: false
  })
  const record = { bot, stats, timers: [] }
  bots.push(record)

  bot._client.on('packet', (_data, meta) => {
    if (meta.name in stats.packets) stats.packets[meta.name]++
  })
  bot.on('chunkColumnLoad', () => { stats.chunksLoaded++ })
  bot.on('chunkColumnUnload', () => { stats.chunksUnloaded++ })
  bot.on('entitySpawn', () => { stats.entitiesSeen++ })
  bot.on('forcedMove', () => {
    stats.forcedMoves++
    // The benchmark teleports each bot once in the first ~60 s. Later forced moves are the
    // server correcting the bot: rubber-banding.
    if (Date.now() - started > 90 * 1000) stats.forcedMovesAfterSettle++
  })
  bot.once('spawn', () => {
    stats.spawned = true
    stats.loginMs = Date.now() - started - stats.connectStartedMs
    log(`${name} spawned after ${stats.loginMs} ms`)
    startWalking(record)
  })
  bot.on('kicked', (reason) => {
    stats.kicked = typeof reason === 'string' ? reason : JSON.stringify(reason)
    log(`${name} kicked: ${stats.kicked}`)
  })
  bot.on('error', (err) => {
    stats.error = String(err && err.message ? err.message : err)
    log(`${name} error: ${stats.error}`)
  })
  bot.on('end', (reason) => {
    stats.endedMs = Date.now() - started
    stats.endReason = String(reason)
    for (const t of record.timers) clearInterval(t)
  })
}

function startWalking (record) {
  const { bot, stats } = record
  // Wait for the benchmark's teleport before walking.
  setTimeout(() => {
    if (!bot.entity) return
    bot.setControlState('forward', true)
    record.timers.push(setInterval(() => {
      if (!bot.entity) return
      const yaw = Math.random() * Math.PI * 2 - Math.PI
      bot.look(yaw, 0, true).catch(() => {})
      bot.setControlState('sprint', Math.random() < 0.5)
    }, 2500 + Math.floor(Math.random() * 2000)))
    record.timers.push(setInterval(() => {
      if (!bot.entity) return
      bot.setControlState('jump', Boolean(bot.entity.isCollidedHorizontally))
    }, 250))
    record.timers.push(setInterval(() => {
      if (bot.player && typeof bot.player.ping === 'number') stats.pingSamples.push(bot.player.ping)
    }, 5000))
  }, 20 * 1000)
}

function summarize () {
  const all = bots.map(b => b.stats)
  const spawned = all.filter(s => s.spawned)
  const sum = (f) => all.reduce((a, s) => a + f(s), 0)
  const mean = (xs) => xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : null
  const pings = all.flatMap(s => s.pingSamples)
  const packetTotals = {}
  for (const n of WATCHED) packetTotals[n] = sum(s => s.packets[n])
  const seconds = (Date.now() - started) / 1000
  return {
    requested: opts.count,
    spawned: spawned.length,
    kicked: all.filter(s => s.kicked).length,
    errors: all.filter(s => s.error).length,
    disconnectedEarly: all.filter(s => s.endedMs !== null && s.endedMs < (opts.duration - 5) * 1000).length,
    loginMsMean: mean(spawned.map(s => s.loginMs)),
    loginMsMax: spawned.length ? Math.max(...spawned.map(s => s.loginMs)) : null,
    chunks_per_bot: spawned.length ? Math.round(sum(s => s.chunksLoaded) / spawned.length) : 0,
    entitiesSeenPerBot: spawned.length ? Math.round(sum(s => s.entitiesSeen) / spawned.length) : 0,
    forcedMovesAfterSettle: sum(s => s.forcedMovesAfterSettle),
    pingMsMean: mean(pings),
    pingMsMax: pings.length ? Math.max(...pings) : null,
    seconds,
    packetsPerSecond: Object.fromEntries(Object.entries(packetTotals)
      .map(([k, v]) => [k, Math.round(v / seconds)])),
    kickReasons: all.filter(s => s.kicked).map(s => `${s.name}: ${s.kicked}`).slice(0, 10),
    errorMessages: all.filter(s => s.error).map(s => `${s.name}: ${s.error}`).slice(0, 10)
  }
}

function finish () {
  for (const { bot } of bots) {
    try { bot.quit('benchmark finished') } catch (_) {}
  }
  setTimeout(() => {
    const result = { options: opts, summary: summarize(), bots: bots.map(b => b.stats) }
    fs.writeFileSync(opts.out, JSON.stringify(result, null, 2))
    log('summary', JSON.stringify(result.summary))
    process.exit(0)
  }, 3000)
}

log(`starting ${opts.count} bots against ${opts.host}:${opts.port} as ${opts.version}`)
for (let i = 0; i < opts.count; i++) {
  setTimeout(() => makeBot(i), i * opts.stagger)
}
setTimeout(finish, opts.duration * 1000)
process.on('SIGINT', finish)
