-- Super Metroid (JU, CRC32 D63ED5F8) companion: status, gear and the explored map. Reads WRAM only.
-- Addresses: ~/Projects/agent-docs/snes-duo/research/ram-map-super-metroid.md (all verified unless marked U).
local STATE = 0x7E0998
local MAP = 0x7E07F7

local AREAS = { [0] = "CRATERIA", "BRINSTAR", "NORFAIR", "WRECKED SHIP", "MARIDIA", "TOURIAN", "CERES", "DEBUG" }
local BEAMS = {
  { "CHARGE", 0x1000 }, { "ICE", 0x0002 }, { "WAVE", 0x0001 }, { "SPAZER", 0x0004 }, { "PLASMA", 0x0008 },
}
local GEAR = {
  { "VARIA", 0x0001 }, { "GRAVITY", 0x0020 }, { "MORPH", 0x0004 }, { "BOMBS", 0x1000 },
  { "SPRING", 0x0002 }, { "SCREW", 0x0008 }, { "HI-JUMP", 0x0100 }, { "SPACE JUMP", 0x0200 },
  { "SPEED", 0x2000 }, { "GRAPPLE", 0x4000 }, { "X-RAY", 0x8000 },
}
-- The six rows the board's status page shows (indices into GEAR).
local SHORT = { 1, 2, 3, 4, 7, 9 }
local RESERVE = { [0] = "", "AUTO", "MANUAL ?" } -- 2 (manual) is unverified

-- Only Crateria (0) and Ceres (6) were seen in the research run; the rest carry a "?".
local function area_name(a)
  local name = AREAS[a]
  if not name then return "?" end
  return (a == 0 or a == 6) and name or (name .. " ?")
end

local function u16(a) return mem.u16(a) or 0 end

-- WRAM holds power-on noise until the game clears it (the ROM smoke test saw a "paused" game at frame 1). A game is
-- running only when max energy is 99 plus whole tanks (at most 14), energy is at most that, each ammo count is at
-- most its maximum (at most 999), the area is 0-7 and the clock's minutes and seconds are below 60.
local function plausible()
  local max = u16(0x7E09C4)
  if max < 99 or max > 1499 or max % 100 ~= 99 or u16(0x7E09C2) > max then return false end
  for a = 0x7E09C6, 0x7E09CE, 4 do
    local cap = u16(a + 2)
    if cap > 999 or u16(a) > cap then return false end
  end
  return u16(0x7E079F) <= 7 and u16(0x7E09DE) < 60 and u16(0x7E09DC) < 60
end

local function screen_of(s)
  if s >= 0x28 then return "demo" end
  if not plausible() then return "title" end
  if s >= 0x0C and s <= 0x12 then return "paused" end
  if (s >= 0x07 and s <= 0x0B) or s == 0x1B then return "play" end
  if s >= 0x13 and s <= 0x1A then return "dead" end
  return "title"
end

local function rows(defs, equipped, collected)
  local out = {}
  for i, d in ipairs(defs) do
    out[i] = { name = d[1], on = (equipped & d[2]) ~= 0, have = (collected & d[2]) ~= 0 }
  end
  return out
end

-- Missiles always show 3 digits (as on the HUD); supers and power bombs 2 unless the max reaches 100.
local function ammo(label, cur_addr, max_addr)
  local cur, max = u16(cur_addr), u16(max_addr)
  local digits = (label == "MISSILE" or max >= 100) and 3 or 2
  return { label = label, value = string.format("%0" .. digits .. "d", cur), max = max, have = max > 0 }
end

-- 64 x 32 cells: '1' explored, '2' Samus, '0' unexplored. Rebuilt only when the bits or Samus's cell change.
local map_raw, map_sx, map_sy, map_cells = nil, nil, nil, ""

local function explored_map()
  local raw = mem.bytes(MAP, 256)
  if not raw then return "" end
  local sx = u16(0x7E07A1) + (u16(0x7E0AF6) >> 8)
  local sy = u16(0x7E07A3) + (u16(0x7E0AFA) >> 8) + 1 -- the explored map's first row is padding
  if raw == map_raw and sx == map_sx and sy == map_sy then return map_cells end
  local b = { string.byte(raw, 1, 256) }
  local cells, n = {}, 0
  for r = 0, 31 do
    for c = 0, 63 do
      n = n + 1
      if r == sy and c == sx then
        cells[n] = "2"
      else
        local byte = b[(c >> 5) * 0x80 + r * 4 + ((c & 31) >> 3) + 1]
        cells[n] = (byte & (0x80 >> (c & 7))) ~= 0 and "1" or "0"
      end
    end
  end
  map_raw, map_sx, map_sy, map_cells = raw, sx, sy, table.concat(cells)
  return map_cells
end

-- Pause handling: follow the game's pause screen while paused, then return to the page shown before.
local shown_for_pause, before_pause = nil, "status"

function update(ui)
  ui = ui or {}
  local page = ui.page or "status"
  local s = u16(STATE) & 0xFF
  local screen = screen_of(s)
  local ready = screen ~= "title" and screen ~= "demo"
  local nav
  local paused = ready and s == 0x0F -- the pause screen itself (0C-0E fade in, 10-12 fade out)
  local e = edge("paused", paused)
  if e == "rose" then before_pause = page end
  if paused then
    local want = u16(0x7E0727) == 1 and "items" or "map"
    if want ~= shown_for_pause then
      nav = { navigate = want }
      shown_for_pause = want
    end
  elseif e == "fell" then
    if ready then nav = { navigate = before_pause } end
    shown_for_pause = nil
  end
  if not ready then
    return { screen = screen, ready = false, waiting = true, tab = { [page] = true } } -- never switch pages here
  end
  local energy, max = u16(0x7E09C2), u16(0x7E09C4)
  local total = math.max(0, (max - 99) // 100)
  local found = bits.list(0x7ED870, 64) or {}
  local reserve_mode = u16(0x7E09C0)
  local gear = rows(GEAR, u16(0x7E09A2), u16(0x7E09A4))
  local short = {}
  for i, g in ipairs(SHORT) do short[i] = gear[g] end
  return {
    screen = screen, ready = true, waiting = false, tab = { [page] = true },
    energyShown = string.format("%02d", energy % 100),
    tanksFull = math.min(energy // 100, total), tanksTotal = total,
    hasReserve = reserve_mode ~= 0,
    reserve = string.format("%d/%d %s", u16(0x7E09D6), u16(0x7E09D4), RESERVE[reserve_mode] or ""),
    time = string.format("%02d:%02d:%02d", u16(0x7E09E0), u16(0x7E09DE), u16(0x7E09DC)),
    ammo = {
      ammo("MISSILE", 0x7E09C6, 0x7E09C8), ammo("SUPER", 0x7E09CA, 0x7E09CC), ammo("P.BOMB", 0x7E09CE, 0x7E09D0),
    },
    beams = rows(BEAMS, u16(0x7E09A6), u16(0x7E09A8)),
    gear = gear, gearShort = short,
    itemsFound = #found,
    area = area_name(u16(0x7E079F)),
    map = explored_map(),
    ui = nav,
  }
end
