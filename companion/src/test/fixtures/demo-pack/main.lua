-- SNES Duo demo pack. Reads work RAM only for show; no real game data.
-- manifest.json matches only the synthetic test cartridge built by engine/src/test/native/rom_builder.c
-- (sd_build_test_rom, NTSC A8F458B5 / PAL 7209CCEA), so this pack never runs on a real game.
local SCRATCH = 0x7FFFFF -- last byte of WRAM bank $7F

function update(ui)
  local frame = emu.frame()
  local level = mem.u8(SCRATCH) or 0
  local lit = (frame // 60) % 6
  local pips = {}
  for i = 1, 5 do pips[i] = { on = i <= lit } end
  return {
    frame = frame,
    level = level % 100,
    maxLevel = 99,
    pips = pips,
    items = { { name = "Apple", qty = 3 }, { name = "Key", qty = 1 } },
    pokes = store.get("pokes") or 0,
    counts = store.get("counts") or 0,
  }
end

actions = {}

function actions.poke(n)
  local now = mem.u8(SCRATCH) or 0
  local ok, why = mem.write8(SCRATCH, (now + n) % 256)
  if not ok then return { set = { message = "Not changed: " .. why } } end
  store.set("pokes", (store.get("pokes") or 0) + 1)
  return { set = { message = "Changed WRAM $7FFFFF" } }
end

-- Store only, no memory write: not in the manifest's "writes", so it never asks and shows the store being kept.
function actions.count()
  local n = (store.get("counts") or 0) + 1
  store.set("counts", n)
  return { set = { message = "Counted " .. n } }
end
