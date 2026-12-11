-- Super Mario World (USA, CRC32 B19ED489) companion: level and world. Reads WRAM only.
-- Addresses: ~/Projects/agent-docs/snes-duo/research/ram-map-super-mario-world.md
-- U = unverified (Yoshi, the "all 5 dragon coins" bits, and the P-switch / star timers from SMW Central).
local MODE = 0x7E0100

local POWER = { [0] = "SMALL", "BIG", "CAPE", "FIRE" }
local RESERVE = { "mushroom", "flower", "star", "feather" } -- $0DC2: 1-4
local SUBMAPS = {
  [0] = "MAIN MAP", "YOSHI'S ISLAND", "VANILLA DOME", "FOREST OF ILLUSION", "VALLEY OF BOWSER", "SPECIAL",
  "STAR WORLD",
}
-- Translevel ($13BF) names. $14 and $28-$2A were identified on screen in the research run; the others are the
-- community level numbers (level $004-$009, $015, $101-$103) for Yoshi's Island and Donut Plains. Any other
-- translevel shows as "LEVEL n" with n in decimal.
local LEVELS = {
  [0x04] = "DONUT GHOST HOUSE", [0x07] = "MORTON'S CASTLE", [0x08] = "GREEN SWITCH PALACE",
  [0x09] = "DONUT PLAINS 2", [0x14] = "YELLOW SWITCH PALACE", [0x15] = "DONUT PLAINS 1",
  [0x25] = "IGGY'S CASTLE", [0x26] = "YOSHI'S ISLAND 4", [0x27] = "YOSHI'S ISLAND 3", [0x28] = "YOSHI'S HOUSE",
  [0x29] = "YOSHI'S ISLAND 1", [0x2A] = "YOSHI'S ISLAND 2",
}
local PALACES = {
  { name = "YELLOW", addr = 0x7E1F28 }, { name = "GREEN", addr = 0x7E1F27 },
  { name = "RED", addr = 0x7E1F2A }, { name = "BLUE", addr = 0x7E1F29 },
}

local function u8(a) return mem.u8(a) or 0 end

-- WRAM holds power-on noise until the game clears it (the ROM smoke test saw "ready" at frames 1-13). A game is
-- running only when the mode is a known one ($00-$29), lives (stored minus 1) are at most 99, the timer bytes are
-- digits and the reserve item is 0-4.
local function plausible(mode)
  if mode > 0x29 or u8(0x7E0DBE) > 98 or u8(0x7E0DC2) > 4 then return false end
  for a = 0x7E0F31, 0x7E0F33 do
    if u8(a) > 9 then return false end
  end
  return true
end

local function screen_of(mode)
  if not plausible(mode) then return "title" end
  if mode == 0x14 then return "level" end
  if mode == 0x0D or mode == 0x0E then return "overworld" end
  if mode <= 0x0A then return "title" end
  return "loading"
end

local function beaten_count()
  local raw = mem.bytes(0x7E1EA2, 96)
  if not raw then return 0 end
  local n = 0
  for _, b in ipairs({ string.byte(raw, 1, 96) }) do
    if b & 0x80 ~= 0 then n = n + 1 end
  end
  return n
end

function update(ui)
  ui = ui or {}
  local page = ui.page or "level"
  local mode = u8(MODE)
  local screen = screen_of(mode)
  local ready = screen ~= "title"
  local nav
  if edge("level", ready and mode == 0x14) == "rose" then nav = { navigate = "level" } end
  if edge("map", ready and mode == 0x0E) == "rose" then nav = { navigate = "world" } end
  if not ready then
    return { screen = screen, ready = false, waiting = true, tab = { [page] = true } } -- never switch pages here
  end
  local level = u8(0x7E13BF)
  local time = u8(0x7E0F31) * 100 + u8(0x7E0F32) * 10 + u8(0x7E0F33)
  local reserve = RESERVE[u8(0x7E0DC2)]
  local dragon = math.min(u8(0x7E1420), 5)
  local palaces = {}
  for i, p in ipairs(PALACES) do palaces[i] = { name = p.name, on = u8(p.addr) ~= 0 } end
  local yoshi = u8(0x7E187A) ~= 0 and "RIDING" or (u8(0x7E0DC1) ~= 0 and "WITH YOU" or "-")
  local exits = u8(0x7E1F2E)
  -- $0DB3: 0 Mario, 1 Luigi (U: only 0 seen). Luigi's submap, score and bonus stars are his own copies.
  local luigi = u8(0x7E0DB3) == 1
  return {
    screen = screen, ready = true, waiting = false, tab = { [page] = true },
    player = luigi and "LUIGI" or "MARIO",
    world = SUBMAPS[u8(luigi and 0x7E1F12 or 0x7E1F11)] or "",
    levelName = LEVELS[level] or ("LEVEL " .. level),
    time = time, timeLow = screen == "level" and time > 0 and time < 100,
    lives = u8(0x7E0DBE) + 1, coins = u8(0x7E0DBF), bonus = u8(luigi and 0x7E0F49 or 0x7E0F48),
    score = (mem.u24(luigi and 0x7E0F37 or 0x7E0F34) or 0) * 10,
    power = POWER[u8(0x7E0019)] or "",
    reserve = reserve and string.upper(reserve) or "NONE",
    reserveIcon = reserve and ("atlas:icons#" .. reserve) or "",
    yoshi = yoshi,
    dragon = dragon, dragonText = dragon .. "/5",
    -- U: one bit per translevel, highest bit first (SMW Central's order; never seen set in the research run).
    allFiveBefore = (u8(0x7E1F2F + level // 8) & (0x80 >> (level % 8))) ~= 0,
    inLevel = screen == "level",
    pswitch = math.max(u8(0x7E14AD), u8(0x7E14AE)), pswitchMax = 176,
    star = u8(0x7E1490), starMax = 255,
    exits = exits, exitsText = exits .. "/96", exitsMax = 96,
    beaten = beaten_count(),
    palaces = palaces,
    ui = nav,
  }
end
