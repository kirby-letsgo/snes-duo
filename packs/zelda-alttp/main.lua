-- A Link to the Past (USA, CRC32 777AAC2F) companion: items, status and dungeons. Reads WRAM only.
-- Addresses: ~/Projects/agent-docs/snes-duo/research/ram-map-zelda-a-link-to-the-past.md
local T = pack.require("tables")

local MODE = 0x7E0010     -- V
local DUNGEON = 0x7E040C  -- V: $FF outside dungeons, else slot * 2
local WORLD = 0x7E0FFF    -- V: 0 light, 1 dark
local Y_SLOT = 0x7E0202   -- V: 1-20
local ITEM_BASE = 0x7EF33F -- V (poke): item byte = ITEM_BASE + menu slot

local function u8(a) return mem.u8(a) or 0 end
local function u16(a) return mem.u16(a) or 0 end

-- WRAM holds power-on noise for the first second or so, until the game clears it (seen in the ROM smoke run). A file
-- is loaded only when the module is a known one, the max health is a whole number of hearts from 3 to 20, health is
-- at most that, heart pieces are 0-3, magic is at most $80 and the
-- world is light or dark.
local function plausible(mode, max_health)
  if mode > 0x1B or max_health % 8 ~= 0 or max_health < 24 or max_health > 160 then return false end
  local health = u8(0x7EF36D)
  -- Health 0 is allowed in any module: the death spin and a fairy revive happen before module $12.
  if health > max_health then return false end
  return u8(0x7EF36B) <= 3 and u8(0x7EF36E) <= 0x80 and u8(WORLD) <= 1
end

local function screen_of(mode, dungeon)
  if mode <= 0x05 or mode == 0x14 or not plausible(mode, u8(0x7EF36C)) then return "title" end
  if mode == 0x12 then return "gameover" end
  if mode == 0x13 or mode == 0x16 or mode == 0x19 or mode == 0x1A then return "victory" end
  if mode == 0x07 and dungeon ~= 0xFF then return "dungeon" end
  if mode == 0x0E then return "menu" end
  return "field"
end

local function hearts_text(health, max)
  local half = (health % 8) >= 4 and "½" or ""
  return (health // 8) .. half .. " / " .. (max // 8)
end

local function items(y)
  local out = {}
  for slot = 1, 20 do
    local name = T.item(slot, u8(ITEM_BASE + slot))
    out[slot] = { slot = slot, name = name or "", owned = name ~= nil, equipped = name ~= nil and slot == y }
  end
  return out
end

local function gear()
  local out = {}
  local function add(name) if name then out[#out + 1] = { name = name } end end
  add(T.SWORDS[u8(0x7EF359)])
  add(T.SHIELDS[u8(0x7EF35A)])
  add(T.MAILS[u8(0x7EF35B)])
  add(T.GLOVES[u8(0x7EF354)])
  if u8(0x7EF355) ~= 0 then add("Pegasus Boots") end
  if u8(0x7EF356) ~= 0 then add("Zora's Flippers") end
  if u8(0x7EF357) ~= 0 then add("Moon Pearl") end
  return out
end

local function bottles()
  local out = {}
  for i = 0, 3 do
    local name = T.BOTTLES[u8(0x7EF35C + i)]
    if name then out[#out + 1] = { name = name } end
  end
  return out
end

local function pendants()
  local held = u8(0x7EF374)
  local out = {}
  for i, p in ipairs(T.PENDANTS) do
    out[i] = { icon = "atlas:icons#pendant-" .. (bits.test(held, p.bit) and p.color or "empty") }
  end
  return out
end

-- Map / compass / big key words: dungeon slot s is bit 15 - s. Keys: live for the current dungeon, else the
-- per-dungeon copy (the castle uses slot 0).
local function dungeons(here)
  local map, compass, big = u16(0x7EF368), u16(0x7EF364), u16(0x7EF366)
  local live = u8(0x7EF36F)
  local out = {}
  for slot = 1, 13 do
    local bit = 15 - slot
    local key_slot = slot == 1 and 0 or slot
    local is_here = here == slot or (slot == 1 and here == 0)
    out[slot] = {
      slot = slot, name = T.DUNGEONS[slot],
      map = bits.test(map, bit), compass = bits.test(compass, bit), bigKey = bits.test(big, bit),
      keys = is_here and live or u8(0x7EF37C + key_slot), here = is_here,
      -- U: only the castle's map/compass/big-key bits were verified.
    }
  end
  return out
end

function update(ui)
  ui = ui or {}
  local page = ui.page or "items"
  local mode, dungeon = u8(MODE), u8(DUNGEON)
  local screen = screen_of(mode, dungeon)
  local ready = screen ~= "title"
  -- In a dungeon, menus, text and the map (modules $0E-$11) keep $040C, so they don't flip the page.
  local in_dungeon = ready and dungeon ~= 0xFF and mode >= 0x06 and mode ~= 0x12 and mode ~= 0x14
  local nav
  local e = edge("dungeon", in_dungeon)
  if e == "rose" then nav = { navigate = "dungeons" } elseif e == "fell" then nav = { back = true } end
  if not ready then
    return { screen = screen, ready = false, waiting = true, tab = { [page] = true } } -- never switch pages here
  end
  local here = dungeon ~= 0xFF and dungeon // 2 or -1
  local health, max = u8(0x7EF36D), u8(0x7EF36C)
  local y = u8(Y_SLOT)
  local list = items(y)
  local cost = u8(0x7EF37B)
  return {
    screen = screen, ready = true, waiting = false, tab = { [page] = true },
    health = health, healthMax = max, hearts = hearts_text(health, max),
    magic = u8(0x7EF36E), magicMax = 128,
    magicCost = cost == 1 and "½ magic" or (cost == 2 and "¼ magic" or ""),
    rupees = u16(0x7EF360),
    bombs = u8(0x7EF343), bombsMax = 10 + 5 * u8(0x7EF370),
    arrows = u8(0x7EF377), arrowsMax = 30 + 5 * u8(0x7EF371),
    heartPieces = u8(0x7EF36B),
    yItem = (list[y] and list[y].owned) and list[y].name or "-",
    items = list, gear = gear(), bottles = bottles(),
    pendants = pendants(), crystalCount = bits.count(u8(0x7EF37A) & 0x7F),
    world = u8(WORLD) == 1 and "Dark World" or "Light World",
    dungeons = dungeons(here),
    dungeonName = (here >= 1 and T.DUNGEONS[here]) or (here == 0 and T.DUNGEONS[1]) or "",
    ui = nav,
  }
end
