-- Item names for the Chrono Trigger pack. Only ids the RAM-map run saw on screen are named; the rest show their
-- kind and id (the full name table is game text and isn't copied here).
local Items = {}

local NAMES = {
  [0x01] = "Wood Sword", [0x02] = "Iron Blade", [0x5B] = "Hide Tunic", [0x7C] = "Hide Cap",
  [0x95] = "Bandana", [0xBD] = "Tonic", [0xC0] = "Ether", [0xD6] = "Pendant",
}

local KINDS = {
  { 0x01, 0x5A, "Weapon" }, { 0x5B, 0x7B, "Armor" }, { 0x7C, 0x93, "Helmet" },
  { 0x95, 0xBB, "Accessory" }, { 0xBD, 0xE7, "Item" },
}

function Items.name(id)
  if id == 0 then return "-" end
  if NAMES[id] then return NAMES[id] end
  for _, k in ipairs(KINDS) do
    if id >= k[1] and id <= k[2] then return string.format("%s %02X", k[3], id) end
  end
  return string.format("Item %02X", id)
end

return Items
