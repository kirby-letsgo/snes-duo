-- Names for the Super Mario Kart pack (ids from the RAM map; course order as recorded there).
local T = {}

T.DRIVERS = {
  [0x00] = "MARIO", [0x02] = "LUIGI", [0x04] = "BOWSER", [0x06] = "PEACH",
  [0x08] = "DK JR", [0x0A] = "KOOPA", [0x0C] = "TOAD", [0x0E] = "YOSHI",
}
T.ITEMS = { [0] = "MUSHROOM", "FEATHER", "STAR", "BANANA", "GREEN SHELL", "RED SHELL", "GHOST", "COIN", "LIGHTNING" }
T.MODES = { [0x00] = "GRAND PRIX", [0x02] = "MATCH RACE", [0x04] = "TIME TRIAL", [0x06] = "BATTLE" }
T.CC = { [0x00] = "50cc", [0x02] = "100cc", [0x04] = "150cc" }
T.CUPS = { [0] = "MUSHROOM CUP", "FLOWER CUP", "STAR CUP", "SPECIAL CUP" }
-- Seen on screen in the RAM-map run: 01, 07, 09, 0C, 0D, 0F-17. The other 10 (00, 02-06, 08, 0A, 0B, 0E) follow the
-- community order, which matched every checked id; they belong on the Plan 5 Task 20 ROM checklist.
T.COURSES = {
  [0x00] = "MARIO CIRCUIT 3", [0x01] = "GHOST VALLEY 2", [0x02] = "DONUT PLAINS 2", [0x03] = "BOWSER CASTLE 2",
  [0x04] = "VANILLA LAKE 2", [0x05] = "RAINBOW ROAD", [0x06] = "KOOPA BEACH 2", [0x07] = "MARIO CIRCUIT 1",
  [0x08] = "GHOST VALLEY 3", [0x09] = "BOWSER CASTLE 3", [0x0A] = "CHOCO ISLAND 2", [0x0B] = "DONUT PLAINS 3",
  [0x0C] = "VANILLA LAKE 1", [0x0D] = "KOOPA BEACH 1", [0x0E] = "MARIO CIRCUIT 4", [0x0F] = "MARIO CIRCUIT 2",
  [0x10] = "GHOST VALLEY 1", [0x11] = "BOWSER CASTLE 1", [0x12] = "CHOCO ISLAND 1", [0x13] = "DONUT PLAINS 1",
  [0x14] = "BATTLE COURSE 3", [0x15] = "BATTLE COURSE 4", [0x16] = "BATTLE COURSE 1", [0x17] = "BATTLE COURSE 2",
}

return T
