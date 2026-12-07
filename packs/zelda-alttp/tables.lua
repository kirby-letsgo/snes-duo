-- Names for the A Link to the Past pack, written from the RAM map's encodings (no game data copied).
local T = {}

-- Menu slot (1-20, item byte at $7EF33F + slot) -> name, or names by value (1-based).
local ITEMS = {
  { "Bow", "Bow", "Silver Bow", "Silver Bow" },
  { "Boomerang", "Magic Boomerang" },
  "Hookshot",
  "Bombs",
  { "Mushroom", "Magic Powder" },
  "Fire Rod",
  "Ice Rod",
  "Bombos",
  "Ether",
  "Quake",
  "Lamp",
  "Hammer",
  { "Shovel", "Flute", "Flute" },
  "Bug Net",
  "Book",
  "Bottle",
  "Somaria",
  "Byrna",
  "Cape",
  { "Letter", "Mirror" }, -- value 1 is the letter graphic, 2 the Magic Mirror
}

-- The item in menu slot [slot] holding [value], or nil when it's empty.
function T.item(slot, value)
  if value == 0 then return nil end
  local names = ITEMS[slot]
  if type(names) == "string" then return names end
  return names[value] or names[#names]
end

T.SWORDS = { "Fighter Sword", "Master Sword", "Tempered Sword", "Golden Sword" }
T.SHIELDS = { "Fighter Shield", "Fire Shield", "Mirror Shield" }
T.MAILS = { [0] = "Green Mail", "Blue Mail", "Red Mail" }
T.GLOVES = { "Power Glove", "Titan's Mitt" }
T.BOTTLES = { "Mushroom", "Empty", "Red Potion", "Green Potion", "Blue Potion", "Fairy", "Bee", "Good Bee" }

-- Dungeon rows, by slot ($040C / 2). Slot 0 (sewers) is folded into the castle row, as the game does for keys.
T.DUNGEONS = {
  "Castle", "Eastern", "Desert", "Aga Tower", "Swamp", "Dark Palace", "Mire", "Skull Woods", "Ice",
  "Hera", "Thieves", "Turtle Rock", "Ganon's Tower",
}

-- Pendants by bit of $7EF374 (verified by poke), in the game's order.
T.PENDANTS = {
  { bit = 2, color = "green" },
  { bit = 1, color = "blue" },
  { bit = 0, color = "red" },
}

return T
