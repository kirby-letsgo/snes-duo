-- Super Mario RPG (USA, CRC32 1B8A0625) companion: party, battle and gear. Reads WRAM and SA-1 I-RAM only.
-- Addresses: ~/Projects/agent-docs/snes-duo/research/ram-map-super-mario-rpg.md
local ROOM, PARTY_COUNT, MENU = 0x003030, 0x003032, 0x003112 -- SA-1 I-RAM (V, partial, V)
local MARIO = 0x7FF800                                         -- V
-- Other characters' blocks (U), in the order they join the party.
local JOINERS = {
  { name = "Mallow", base = 0x7FF850, tint = "mallow" }, { name = "Geno", base = 0x7FF83C, tint = "geno" },
  { name = "Bowser", base = 0x7FF828, tint = "bowser" }, { name = "Toadstool", base = 0x7FF814, tint = "toadstool" },
}
local BATTLE_HP = 0x7EFA91 -- V for slot 1; slots 2-3 at +$80 (U)

local function u8(a) return mem.u8(a) or 0 end
local function u16(a) return mem.u16(a) or 0 end

local function member(name, base, tint, note)
  return {
    name = name, initial = string.sub(name, 1, 1), tint = tint, note = note, isMario = name == "Mario",
    level = u8(base), hp = u16(base + 1), hpMax = u16(base + 3), exp = u16(base + 0x0A),
  }
end

local function item(id) return id == 0xFF and "-" or string.format("#%02X", id) end

local function battle_slots(names)
  local out = {}
  for n = 0, 2 do
    local hp, max = u16(BATTLE_HP + 0x80 * n), u16(BATTLE_HP + 2 + 0x80 * n)
    if max >= 1 and max <= 999 and hp <= max then
      -- Slot 1 (Mario) is verified; slots 2-3 are unverified and say so.
      local label = names[n + 1] or ("Slot " .. (n + 1))
      out[#out + 1] = { slot = n + 1, label = n == 0 and label or (label .. " ?"), hp = hp, hpMax = max }
    end
  end
  return out
end

function update(ui)
  ui = ui or {}
  local page = ui.page or "party"
  local room = u8(ROOM)
  if room == 0 then
    return { screen = "title", ready = false, waiting = true, tab = { [page] = true } }
  end
  local screen = u8(MENU) == 0xEF and "cutscene" or "field"
  local members = { member("Mario", MARIO, "mario", "") }
  local count = math.max(1, math.min(u8(PARTY_COUNT), 5))
  for i = 1, count - 1 do
    local j = JOINERS[i]
    members[#members + 1] = member(j.name, j.base, j.tint, "(?)")
  end
  local names = {}
  for i, m in ipairs(members) do names[i] = m.name end
  return {
    screen = screen, ready = true, waiting = false, tab = { [page] = true },
    fp = u8(0x7FF8B1), fpMax = u8(0x7FF8B2), coins = u16(0x7FF8AF), frog = u16(0x7FF8B3),
    room = room, members = members, slots = battle_slots(names),
    stats = {
      speed = u8(MARIO + 5), attack = u8(MARIO + 6), defense = u8(MARIO + 7),
      magicAttack = u8(MARIO + 8), magicDefense = u8(MARIO + 9),
    },
    weapon = item(u8(MARIO + 0x0C)), armor = item(u8(MARIO + 0x0D)), accessory = item(u8(MARIO + 0x0E)),
  }
end
