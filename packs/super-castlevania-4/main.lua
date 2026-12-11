-- Super Castlevania IV (USA, CRC32 B64FFB12) companion: status and boss. Reads WRAM only.
-- Addresses: ~/Projects/agent-docs/snes-duo/research/ram-map-super-castlevania-iv.md
local SUBS = { [0] = "NONE", "DAGGER", "AXE", "HOLY WATER", "CROSS", "STOPWATCH" }
local SUB_ICONS = { "dagger", "axe", "holy-water", "cross", "stopwatch" }
local WHIPS = { [0] = "LEATHER", "CHAIN", "LONG CHAIN" }
local SHOTS = { [0] = "", "II", "III" }
-- $0086 -> HUD "BLOCK x-y", read from the HUD after respawning at each value (each entry +-1).
local BLOCKS = {
  { 0x00, 0x01, "1-1" }, { 0x02, 0x04, "1-2" }, { 0x05, 0x07, "1-3" }, { 0x08, 0x08, "2-1" },
  { 0x09, 0x09, "2-2" }, { 0x0A, 0x0B, "2-3" }, { 0x0C, 0x0C, "3-1" }, { 0x0D, 0x0D, "3-2" },
  { 0x0E, 0x11, "3-3" }, { 0x12, 0x14, "4-1" }, { 0x15, 0x15, "4-2" }, { 0x16, 0x16, "4-3" },
  { 0x17, 0x17, "4-4" }, { 0x18, 0x18, "5-1" }, { 0x19, 0x19, "5-2" }, { 0x1A, 0x1B, "6-1" },
  { 0x1C, 0x1E, "6-2" }, { 0x1F, 0x22, "6-3" }, { 0x23, 0x25, "7-1" }, { 0x26, 0x29, "7-2" },
  { 0x2A, 0x2B, "8-1" }, { 0x2C, 0x2D, "8-2" }, { 0x2E, 0x2F, "9-1" },
}

local function u8(a) return mem.u8(a) or 0 end

-- $0070 values seen in a running game (research note): 03/04 loading, 05 play, 06/0B next block, 09 stage clear.
local MODES = { [0x03] = true, [0x04] = true, [0x05] = true, [0x06] = true, [0x09] = true, [0x0B] = true }

-- WRAM holds power-on noise until the game clears it. A game is running only when the mode is a known in-game one,
-- both HP bars are at most 16, the whip is 0-2, the subweapon 0-5, and hearts and timer are packed BCD.
local function plausible(mode)
  return MODES[mode] ~= nil and u8(0x7E13F4) <= 16 and u8(0x7E13F6) <= 16 and u8(0x7E0092) <= 2
    and u8(0x7E008E) <= 5 and bcd.byte(u8(0x7E13F2)) ~= nil and bcd.read(0x7E13F0, 2) ~= nil
end

local function block(index)
  for _, b in ipairs(BLOCKS) do
    if index >= b[1] and index <= b[2] then return b[3] end
  end
  return "9+"
end

function update(ui)
  ui = ui or {}
  local page = ui.page or "status"
  local mode = u8(0x7E0070)
  local boss = u8(0x7E00B8) == 1
  local ready = plausible(mode)
  local nav
  local e = edge("boss", ready and boss)
  if e == "rose" then nav = { navigate = "boss" } elseif e == "fell" and ready then nav = { back = true } end
  if not ready then
    return { screen = "title", ready = false, waiting = true, tab = { [page] = true } } -- never switch pages here
  end
  local screen
  if mode == 9 then
    screen = "clear"
  elseif mode ~= 5 then
    screen = "loading"
  elseif boss then
    screen = "boss"
  elseif u8(0x7E0066) == 1 then
    screen = "paused"
  else
    screen = "play"
  end
  local sub = u8(0x7E008E)
  local whip = math.min(u8(0x7E0092), 2)
  return {
    screen = screen, ready = true, waiting = false, tab = { [page] = true },
    hp = u8(0x7E13F4), enemy = u8(0x7E13F6),
    bossHp = mem.u16(0x7E0586) or 0, arena = u8(0x7E13E2) == 0xFF,
    hearts = bcd.byte(u8(0x7E13F2)) or 0,
    lives = string.format("%02d", math.max(0, u8(0x7E007C) - 1)),
    whipLevel = whip + 1, whipName = WHIPS[whip],
    shot = SHOTS[u8(0x7E0090)] or "", -- U: II/III only seen by poke, never picked up in play
    sub = SUBS[sub],
    subIcon = SUB_ICONS[sub] and ("atlas:icons#" .. SUB_ICONS[sub]) or "",
    time = bcd.read(0x7E13F0, 2) or 0,
    score = string.format("%09d", (bcd.read(0x7E1F40, 4) or 0) * 10),
    stage = block(u8(0x7E0086)),
    ui = nav,
  }
end
