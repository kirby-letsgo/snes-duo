-- Super Mario RPG (USA, CRC32 1B8A0625) companion: party, battle and gear. Reads WRAM and SA-1 I-RAM only.
-- Addresses: ~/Projects/agent-docs/snes-duo/research/ram-map-super-mario-rpg.md
local ROOM, PARTY_COUNT, MENU = 0x003030, 0x003032, 0x003112 -- SA-1 I-RAM (V, partial, V)
local MARIO = 0x7FF800                                         -- V
-- Other characters' blocks (U: layout and join order unverified), in the order they join the party.
local JOINERS = {
  { name = "Mallow", base = 0x7FF850, tint = "mallow" }, { name = "Geno", base = 0x7FF83C, tint = "geno" },
  { name = "Bowser", base = 0x7FF828, tint = "bowser" }, { name = "Toadstool", base = 0x7FF814, tint = "toadstool" },
}
local BATTLE_HP = 0x7EFA91 -- V for slot 1; slots 2-3 at +$80 (U: labels assume the party order)
-- $FF for the whole battle (from ~45 frames into the transition to the end); 0 or 3 on the field. Seen in three
-- Terrapin battles in Bowser's Keep with Mario alone (research note, "In-battle flag"). The battle block keeps the
-- last fight's numbers afterwards, so the slots are read only while this is set.
local IN_BATTLE = 0x7E00F0
-- Only the id the research run saw on the Equip screen; other equipment shows as "Equipped".
local GEAR_NAMES = { [0x05] = "Hammer" }

local function u8(a) return mem.u8(a) or 0 end
local function u16(a) return mem.u16(a) or 0 end

local function member(name, base, tint)
  return {
    name = name, initial = string.sub(name, 1, 1), tint = tint, isMario = name == "Mario",
    level = u8(base), hp = u16(base + 1), hpMax = u16(base + 3), exp = u16(base + 0x0A),
  }
end

local function item(id)
  if id == 0xFF then return "-" end
  return GEAR_NAMES[id] or "Equipped"
end

local function battle_slots(names, in_battle)
  local out = {}
  if not in_battle then return out end
  for n = 0, 2 do
    local hp, max = u16(BATTLE_HP + 0x80 * n), u16(BATTLE_HP + 2 + 0x80 * n)
    if max >= 1 and max <= 999 and hp <= max then
      out[#out + 1] = { slot = n + 1, label = names[n + 1] or ("Ally " .. (n + 1)), hp = hp, hpMax = max }
    end
  end
  return out
end

-- WRAM holds power-on noise until a save is loaded, and the room id alone has passed for a game. A game is running
-- only when the room is set, Mario's level is 1-30, his HP is at most his max HP (1-999) and FP is at most max FP
-- (at most 99).
local function plausible()
  if u8(ROOM) == 0 then return false end
  local level, hp, max = u8(MARIO), u16(MARIO + 1), u16(MARIO + 3)
  if level < 1 or level > 30 or max < 1 or max > 999 or hp > max then return false end
  local fp, fp_max = u8(0x7FF8B1), u8(0x7FF8B2)
  return fp_max <= 99 and fp <= fp_max
end

function update(ui)
  ui = ui or {}
  local page = ui.page or "party"
  if not plausible() then
    return { screen = "title", ready = false, waiting = true, tab = { [page] = true } }
  end
  local in_battle = u8(IN_BATTLE) == 0xFF
  local screen = in_battle and "battle" or (u8(MENU) == 0xEF and "cutscene" or "field")
  local members = { member("Mario", MARIO, "mario") }
  local count = math.max(1, math.min(u8(PARTY_COUNT), 5))
  for i = 1, count - 1 do
    local j = JOINERS[i]
    members[#members + 1] = member(j.name, j.base, j.tint)
  end
  local names = {}
  for i, m in ipairs(members) do names[i] = m.name end
  return {
    screen = screen, ready = true, waiting = false, tab = { [page] = true },
    fp = u8(0x7FF8B1), fpMax = u8(0x7FF8B2), coins = u16(0x7FF8AF), frog = u16(0x7FF8B3),
    room = u8(ROOM), members = members, slots = battle_slots(names, in_battle),
    stats = {
      speed = u8(MARIO + 5), attack = u8(MARIO + 6), defense = u8(MARIO + 7),
      magicAttack = u8(MARIO + 8), magicDefense = u8(MARIO + 9),
    },
    weapon = item(u8(MARIO + 0x0C)), armor = item(u8(MARIO + 0x0D)), accessory = item(u8(MARIO + 0x0E)),
  }
end
