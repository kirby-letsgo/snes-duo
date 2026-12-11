-- Super Mario Kart (USA, CRC32 CD80DB86) companion: race, cup and the player's records. Reads WRAM only;
-- records are the player's own times, kept with store.* (not game memory).
-- Addresses: ~/Projects/agent-docs/snes-duo/research/ram-map-super-mario-kart.md
local T = pack.require("tables")

local SCREEN = 0x7E0036
local RANKS = 0x7E010E -- 8 x u16 kart struct bases by place

local function u8(a) return mem.u8(a) or 0 end

-- Three BCD bytes [hundredths, seconds, minutes] -> hundredths, or nil.
local function bcd_time(h, s, m)
  local hh, ss, mm = bcd.byte(h), bcd.byte(s), bcd.byte(m)
  if not (hh and ss and mm) then return nil end
  return (mm * 60 + ss) * 100 + hh
end

local function stored_time(addr) return bcd_time(u8(addr), u8(addr + 1), u8(addr + 2)) end

local function fmt(t)
  if not t then return "-'--\"--" end
  return string.format("%d'%02d\"%02d", t // 6000, (t // 100) % 60, t % 100)
end

local function lap_of(byte) return math.min(math.max(byte - 0x7F, 0), 5) end

local function standings()
  local out = {}
  for place = 1, 8 do
    local base = mem.u16(RANKS + 2 * (place - 1)) or 0
    if base >= 0x1000 and base <= 0x1700 then
      local addr = 0x7E0000 + base
      local slot = (base - 0x1000) // 0x100
      out[#out + 1] = {
        slot = slot, pos = place, name = T.DRIVERS[u8(addr + 0x12)] or "",
        lap = lap_of(u8(addr + 0xC1)), points = u8(addr + 0xF0), you = slot == 0, top = place <= 4,
      }
    end
  end
  return out
end

local function by_points(rows)
  local sorted = {}
  for i, r in ipairs(rows) do sorted[i] = r end
  table.sort(sorted, function(a, b)
    if a.points ~= b.points then return a.points > b.points end
    return a.pos < b.pos
  end)
  return sorted
end

local function laps(done)
  local out, best = {}, nil
  for n = 0, done - 1 do
    local t = stored_time(0x7E1D20 + 4 * n)
    out[n + 1] = { n = n + 1, label = "LAP" .. (n + 1), t = t, time = fmt(t), best = false }
    if t and (not best or t < best) then best = t end
  end
  for _, l in ipairs(out) do l.best = best ~= nil and l.t == best; l.t = nil end
  return out, best
end

-- Records are kept per mode, class and race course (0x00-0x13): a 50cc Grand Prix time never beats a 150cc Time
-- Trial one. Keys look like "lap.04.02.0F" (mode, class, course).
local function keys_for(mode, cc, course)
  if course > 0x13 or not T.MODES[mode] or not T.CC[cc] then return nil end -- battle courses keep no records
  local tail = string.format("%02X.%02X.%02X", mode, cc, course)
  return { lap = "lap." .. tail, race = "race." .. tail }
end

-- Version 1.0.0 keyed records by course only, mixing modes and classes; those can't be sorted out, so the first
-- update drops them.
local old_keys_dropped = false
local function drop_old_keys()
  if old_keys_dropped then return end
  old_keys_dropped = true
  for id = 0x00, 0x13 do
    store.set(string.format("lap.%02X", id), nil)
    store.set(string.format("race.%02X", id), nil)
  end
end

-- Saves this race's best lap and total for the course when they beat the stored ones; true if any did.
local function save_records(keys, best_lap, total)
  local better = false
  local function keep(key, t)
    local old = store.get(key)
    if t and (not old or t < old) then
      store.set(key, t)
      better = true
    end
  end
  if not keys then return false end
  keep(keys.lap, best_lap)
  keep(keys.race, total)
  return better
end

-- Every course's records in the current mode and class.
local function records(mode, cc)
  local out = {}
  for id = 0x00, 0x13 do
    local keys = keys_for(mode, cc, id)
    local lap, race = keys and store.get(keys.lap), keys and store.get(keys.race)
    if lap or race then out[#out + 1] = { id = id, course = T.COURSES[id], lap = fmt(lap), race = fmt(race) } end
  end
  return out
end

local new_record = false

-- A record is saved only for a race followed from the start line: the lap byte went $7F, $80 ... $85 one step at a
-- time (as the RAM-map run saw). Joining mid-race or loading a state skips steps, so nothing is saved for it.
-- lap_run: the last byte of an unbroken run in this race, nil before $7F was seen, false once a step was skipped.
local lap_run = nil

local function follow_laps(racing, lap_byte)
  if not racing then
    lap_run = nil
  elseif lap_byte == 0x7F then
    lap_run = 0x7F
  elseif lap_run and lap_byte ~= lap_run then
    lap_run = lap_byte == lap_run + 1 and lap_byte
  end
end

-- WRAM holds power-on noise for a frame or two (the ROM smoke test caught a "race" at frame 1). A race is real only
-- when the mode is GP / Match / Time Trial / Battle, the class is 50/100/150cc and the course id exists.
local function plausible()
  local mode, cc = u8(0x7E002C), u8(0x7E0030)
  return mode <= 0x06 and mode % 2 == 0 and cc <= 0x04 and cc % 2 == 0 and u8(0x7E0124) <= 0x17
end

function update(ui)
  ui = ui or {}
  local page = ui.page or "race"
  drop_old_keys()
  local s = plausible() and u8(SCREEN) or 0x00
  local screen = s == 0x02 and "race" or (s == 0x0E and "battle" or (s == 0x0A and "results" or "menu"))
  local gp = u8(0x7E002C) == 0x00 -- cup, round, lives and points mean something only in Grand Prix
  local nav
  if edge("race", s == 0x02) == "rose" then nav = { navigate = "race" } end
  if edge("results", s == 0x0A and gp) == "rose" then nav = { navigate = "cup" } end
  if screen == "menu" then
    -- never switch pages here; zero keeps the checkered strip all squares
    return { screen = screen, ready = false, waiting = true, zero = 0, tab = { [page] = true } }
  end
  local course = u8(0x7E0124)
  local mode, cc = u8(0x7E002C), u8(0x7E0030)
  local keys = keys_for(mode, cc, course)
  local lap_byte = u8(0x7E10C1)
  local finished = lap_byte == 0x85
  local done = finished and 5 or math.max(lap_of(lap_byte) - 1, 0)
  local lap_list, best_lap = laps(done)
  local total = finished and stored_time(0x7E1D34) or nil
  local race_time = bcd_time(u8(0x7E0101), u8(0x7E0102), u8(0x7E0104))
  follow_laps(s == 0x02, lap_byte)
  local whole_race = lap_run == 0x85 and (race_time or 0) > 0
  if edge("finished", finished and s == 0x02) == "rose" and whole_race then
    new_record = save_records(keys, best_lap, total)
  end
  if not finished then new_record = false end
  local item_state = u8(0x7E0D71)
  local item = item_state == 0xC0 and (T.ITEMS[u8(0x7E0D70)] or "-") or (item_state ~= 0 and "..." or "-")
  local place = u8(0x7E1040) // 2 + 1
  local rows = standings()
  return {
    screen = screen, ready = true, waiting = false, tab = { [page] = true },
    mode = T.MODES[mode] or "", cc = T.CC[cc] or "",
    cup = T.CUPS[u8(0x7E0150)] or "", round = "ROUND " .. (u8(0x7E0152) + 1),
    course = T.COURSES[course] or string.format("COURSE %02X", course),
    lives = tostring(math.max(u8(0x7E0154) - 1, 0)),
    place = tostring(place), suffix = place == 1 and "st" or (place == 2 and "nd" or (place == 3 and "rd" or "th")),
    lap = math.max(lap_of(lap_byte), 1) .. "/5", finished = finished,
    coins = string.format("%02d", u8(0x7E0E00)), item = item,
    time = fmt(race_time),
    laps = lap_list, total = fmt(total),
    totalShown = finished and fmt(total) or fmt(race_time),
    isGP = gp, notGP = not gp,
    -- Standings, place and laps exist only in races against others (Grand Prix, Match Race).
    isRace = u8(0x7E002C) == 0x00 or u8(0x7E002C) == 0x02,
    standings = rows, cupStandings = by_points(rows),
    recordLap = fmt(keys and store.get(keys.lap)),
    recordRace = fmt(keys and store.get(keys.race)),
    newRecord = new_record, records = records(mode, cc),
    zero = 0, -- the checkered strip's pips: all empty, so CSS draws plain squares
    ui = nav,
  }
end
