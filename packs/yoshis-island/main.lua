-- Yoshi's Island (USA Rev 1, CRC32 CF98DDAA) companion: level, world scores and items. Reads WRAM and the
-- Super FX RAM ($70xxxx) only. Addresses: ~/Projects/agent-docs/snes-duo/research/ram-map-yoshis-island.md
local MODE = 0x7E0118
local ITEMS = {
  "+10 STAR", "+20 STAR", "POW", "FULL EGGS", "MAGNIFYING GLASS", "STAR CLOUD", "GREEN MELON", "BLUE MELON",
  "RED MELON",
}
local STATES = {
  level = "Level", paused = "Paused", loading = "Starting", goal = "Goal!", retry = "Retry?", gameover = "Game over",
  map = "Map", bonus = "Bonus game", battle = "Mini-battle", cutscene = "",
}

local function u8(a) return mem.u8(a) or 0 end
local function u16(a) return mem.u16(a) or 0 end

-- WRAM holds power-on noise until the game clears it (the ROM smoke test saw "ready" on about 1 boot in 8). A game
-- is running only when the world is even and at most $0A, the stage is a slot 0-9 or one of the two documented
-- intro values ($0B, $80), lives are at most 999 and the pause state is 0, $13 or $14.
local function plausible()
  local world, stage, pause = u16(0x7E0218), u16(0x7E021A), u8(0x7E0B0F)
  return world % 2 == 0 and world <= 0x0A
    and (stage <= 9 or stage == 0x0B or stage == 0x80)
    and u16(0x7E0379) <= 999
    and (pause == 0 or pause == 0x13 or pause == 0x14)
end

-- The power-on fill can also leave the mode byte looking like a goal or retry screen over cleared (plausible)
-- memory for the first ~70 frames. $7E0030 counts frames once the game's main loop runs and holds still before
-- that (seen in a ROM probe at boot), so the mode is trusted only after the counter has moved since the pack loaded.
local FRAME_COUNT = 0x7E0030
local last_count, alive = nil, false

local function running()
  local c = u8(FRAME_COUNT)
  if last_count ~= nil and c ~= last_count then alive = true end
  last_count = c
  return alive
end

-- Game modes (research note table). Only boot, intro and title ($00-$0A, $37-$39) and the error screens ($41-$44)
-- count as no game; every other mode is inside a loaded game, so the card never flips to the file prompt mid-game.
local function screen_of(m)
  if not running() or not plausible() then return "title" end
  if m == 0x0F then return u8(0x7E0B10) ~= 0 and "paused" or "level" end
  if m >= 0x0B and m <= 0x0E then return "loading" end
  if m == 0x10 or (m >= 0x23 and m <= 0x28) or (m >= 0x31 and m <= 0x33) then return "goal" end
  if (m >= 0x11 and m <= 0x15) or (m >= 0x3A and m <= 0x3E) then return "retry" end
  if m >= 0x1E and m <= 0x22 then return "map" end
  if m >= 0x29 and m <= 0x2C then return "bonus" end
  if m >= 0x2D and m <= 0x30 then return "battle" end
  if m >= 0x34 and m <= 0x36 then return "loading" end -- middle-ring restart
  if m >= 0x16 and m <= 0x1D then return "cutscene" end -- world end, final and credits
  if m == 0x3F or m == 0x40 then return "gameover" end
  return "title"
end

-- Stage slot: 0-7 are x-1 to x-8, 8 extra, 9 bonus. 1-1 entered straight from the new-game intro reads $0B.
local function stage_label(world, stage)
  if stage == 0x0B then stage = 0 end
  if stage <= 7 then return world .. "-" .. (stage + 1) end
  if stage == 8 then return world .. "-Extra" end
  if stage == 9 then return world .. "-Bonus" end
  return "World " .. world
end

local function items()
  local raw = mem.bytes(0x7E0357, 27)
  if not raw then return {} end
  local counts = {}
  for _, id in ipairs({ string.byte(raw, 1, 27) }) do
    if ITEMS[id] then counts[id] = (counts[id] or 0) + 1 end
  end
  local out = {}
  for id = 1, #ITEMS do
    if counts[id] then out[#out + 1] = { id = id, name = ITEMS[id], count = counts[id] } end
  end
  return out
end

local function scores(w)
  local out = {}
  for i = 0, 7 do
    local b = u8(0x7E02B8 + 12 * (w - 1) + i)
    out[i + 1] = { label = w .. "-" .. (i + 1), score = math.min(b & 0x7F, 100), cleared = b & 0x80 ~= 0 }
  end
  return out
end

function update(ui)
  ui = ui or {}
  local page = ui.page or "level"
  local m = u8(MODE)
  local screen = screen_of(m)
  -- This pack has no game-driven page switches, so no `ui` is ever returned (also not while waiting).
  if screen == "title" then
    return { screen = screen, ready = false, waiting = true, tab = { [page] = true } }
  end
  local world = math.min(u16(0x7E0218) // 2, 5) + 1
  local stars, red, flowers = u16(0x7E03B6) // 10, u16(0x7E03B4), u16(0x7E03B8)
  local score = math.min(stars + red + flowers * 10, 100)
  local gsu = m >= 0x0C and m <= 0x10
  local eggs = gsu and math.min((mem.u16(0x701DF6) or 0) // 2, 6) or 0
  local safe = not gsu or ((mem.u16(0x7001B2) or 0x8000) & 0x8000) ~= 0
  local frames = u16(0x7E03A9)
  return {
    screen = screen, ready = true, waiting = false, tab = { [page] = true },
    stage = stage_label(world, u16(0x7E021A)), state = STATES[screen] or "",
    stars = stars, red = red, flowers = flowers, score = score,
    scoreText = stars .. " + " .. red .. " + " .. (flowers * 10) .. " =",
    toGo = score >= 100 and "Perfect!" or ((100 - score) .. " more for 100!"),
    eggs = eggs, babyLost = screen == "level" and not safe,
    lives = u16(0x7E0379), coins = u16(0x7E037B),
    time = string.format("%d:%02d", frames // 3600, (frames // 60) % 60),
    items = items(), scores = scores(world), world = world,
  }
end
