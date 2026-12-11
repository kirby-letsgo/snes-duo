-- Chrono Trigger (USA, CRC32 2D206BF7) companion: party, battle and items. Reads WRAM only.
-- Addresses: ~/Projects/agent-docs/snes-duo/research/ram-map-chrono-trigger.md
local Items = pack.require("items")

local PARTY = 0x7E2980       -- V: 3 active slots, then 7 reserve (U); $80 = empty
local GOLD = 0x7E2C53        -- V: u24
local NAMES = 0x7E2C23       -- V: 6 bytes per character id
local RECORDS = 0x7E2600     -- V: 0x50 bytes per character id
local BATTLE = 0x7E0117      -- V: 0x00 field, 0x80 overworld, 0x01 battle
local COMBATANTS = 0x7E5E2D  -- V: 0x80 bytes per battle slot; party 0-2, enemies 3-10
local LOCATION = 0x7E0100    -- V
local INV_IDS, INV_COUNTS = 0x7E2400, 0x7E2500 -- V

local DEFAULT_NAMES = { [0] = "Crono", "Marle", "Lucca", "Robo", "Frog", "Ayla", "Magus" }
-- Location ids seen in the research run.
local PLACES = {
  [0x001] = "Crono's Kitchen", [0x002] = "Crono's Room", [0x005] = "Millennial Fair",
  [0x006] = "Gato's Clearing", [0x1B7] = "Leene's Bell", [0x1F0] = "1000 A.D.",
}

-- CT text: A-Z $A0-$B9, a-z $BA-$D3, 0-9 $D4-$DD, $FF space, $EF padding, $00 end.
local FONT = { [0xFF] = " ", [0xEF] = "" }
for i = 0, 25 do
  FONT[0xA0 + i] = string.char(65 + i)
  FONT[0xBA + i] = string.char(97 + i)
end
for d = 0, 9 do FONT[0xD4 + d] = tostring(d) end

local function u8(a) return mem.u8(a) or 0 end
local function u16(a) return mem.u16(a) or 0 end

local function name_of(id)
  local raw = mem.bytes(NAMES + 6 * id, 6)
  local name = raw and text.decode(raw, FONT, 0) or ""
  if name == "" then return DEFAULT_NAMES[id] or "" end
  return name
end

local function member(id)
  local r = RECORDS + 0x50 * id
  return {
    id = id, name = name_of(id), level = u8(r + 0x12),
    hp = u16(r + 0x03), hpMax = u16(r + 0x05), mp = u16(r + 0x07), mpMax = u16(r + 0x09),
    next = u16(r + 0x2B),
    helmet = Items.name(u8(r + 0x27)), armor = Items.name(u8(r + 0x28)),
    weapon = Items.name(u8(r + 0x29)), accessory = Items.name(u8(r + 0x2A)),
  }
end

local function party()
  local active, reserve = {}, {}
  for i = 0, 9 do
    local id = u8(PARTY + i)
    if id <= 6 then
      if i < 3 then
        active[#active + 1] = member(id)
      else
        reserve[#reserve + 1] = { id = id, name = name_of(id), level = u8(RECORDS + 0x50 * id + 0x12) }
      end
    end
  end
  return active, reserve
end

local function combatant(slot)
  local b = COMBATANTS + 0x80 * slot
  return u8(b), u16(b + 0x03), u16(b + 0x05)
end

-- Outside a battle ($0117 ~= $01) the combatant blocks keep the last fight, so nothing is listed.
local function battle(active, in_battle)
  local heroes, enemies = {}, {}
  if not in_battle then return heroes, enemies end
  for i, m in ipairs(active) do
    local _, hp, max = combatant(i - 1)
    heroes[i] = { id = m.id, name = m.name, hp = hp, hpMax = max }
  end
  for slot = 3, 10 do
    local id, hp, max = combatant(slot)
    if id ~= 0xFF and max > 1 then
      enemies[#enemies + 1] = { slot = slot, label = "Enemy " .. (#enemies + 1), hp = hp, hpMax = max }
    end
  end
  return heroes, enemies
end

-- The inventory list, rebuilt only when the id or count bytes change (most ticks they don't).
local inv_ids, inv_counts, inv_list = nil, nil, {}

local function inventory()
  local ids, counts = mem.bytes(INV_IDS, 256), mem.bytes(INV_COUNTS, 256)
  if not ids or not counts then return {} end
  if ids == inv_ids and counts == inv_counts then return inv_list end
  local idv, countv = { string.byte(ids, 1, 256) }, { string.byte(counts, 1, 256) }
  local out = {}
  for slot = 1, 256 do
    if idv[slot] ~= 0 then
      out[#out + 1] = { slot = slot - 1, name = Items.name(idv[slot]), count = countv[slot] }
    end
  end
  inv_ids, inv_counts, inv_list = ids, counts, out
  return out
end

function update(ui)
  ui = ui or {}
  local page = ui.page or "party"
  local flag = u8(BATTLE)
  local screen = flag == 0x01 and "battle" or (flag == 0x80 and "overworld" or "field")
  local active, reserve = party()
  -- No game loaded: no active member, or a leader record that isn't plausible (level 1-99, max HP > 0). The
  -- plausibility rule is unverified (zeroed WRAM before a load fails it); the ROM smoke test checks it at boot.
  local lead = active[1]
  local ready = lead ~= nil and lead.level >= 1 and lead.level <= 99 and lead.hpMax > 0
  local nav
  local e = edge("battle", ready and flag == 0x01)
  if e == "rose" then nav = { navigate = "battle" } elseif e == "fell" and ready then nav = { back = true } end
  if not ready then
    return { screen = "title", ready = false, waiting = true, tab = { [page] = true } } -- never switch pages here
  end
  local heroes, enemies = battle(active, flag == 0x01)
  local place = PLACES[u16(LOCATION)] or "" -- only places the research run saw are named
  local time = string.format("%d:%02d", u8(0x7E0403), u8(0x7E0402)) -- hours byte inferred (U)
  return {
    screen = screen, ready = true, waiting = false, tab = { [page] = true },
    gold = mem.u24(GOLD) or 0,
    place = place, time = time,
    where = place ~= "" and (place .. " · " .. time) or time,
    party = active, reserve = reserve, hasReserve = #reserve > 0,
    heroes = heroes, enemies = enemies, noEnemies = #enemies == 0,
    items = inventory(),
    ui = nav,
  }
end
