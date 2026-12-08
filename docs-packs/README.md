# Writing SNES Duo companion packs

A pack is a folder (zipped to import it: ⋮ › Companion pack › Import pack (.zip)…) holding:

| File | What |
|---|---|
| `manifest.json` | `id` (`^[a-z0-9-]{1,64}$`), `name`, `version`, `formatVersion: 3`, `match` (`crc32` of the headerless ROM, `title` for "may work"), `tickHz` (1-30), `layout`, `styles`, `script`, optional `permissions: ["memory-write"]` with `writes` (the `actions.*` names that may write) |
| `layout.json` | widgets: `column`, `row`, `box`, `text`, `bar`, `image`, `spacer`, `list`, `tabs`, `pages`, `button`, `input`, `pips`, `cells` |
| `style.css` | the gba-duo CSS subset (flex, grid, borders, `linear-gradient`, `transform`, `transition`…) |
| `main.lua` | `update(ui)` returns the values the layout binds as `{name}` / `$name`; `actions.*` handle taps |
| `assets/*.atlas.json` | pixel-art icons drawn as text (below): at most 8 sheets of 256 KB, 256 sprites each, sprites 1-64 px a side, 262,144 sprite pixels in all |

The eight bundled packs in `packs/` are worked examples.

## Widgets added for SNES Duo

- **`pips`**: `{ "type": "pips", "value": "$hp", "max": 16 | "maxKey": "$hpMax", "per": 8, "icon": "atlas:icons#heart", "iconPart": "…", "iconEmpty": "…" }`
  - The pip count is `ceil(max / per)`, at most 64.
  - Each `pip` part has class `full`, `empty`, or `part` plus `q1`–`q3`.
  - Without `icon`, style the pips with CSS: `.hp pip.full { background: … }`.
- **`cells`**: `{ "type": "cells", "value": "$map", "columns": 64, "palette": { "1": "#2c8a6c" } }`
  - The value is a string with one character per cell, painted as one bitmap.
  - Size it with CSS, like an image.
- **Keyed `list`**: add `"key": "id"` and each item keeps its node when the list reorders.
- **Atlas images**: `"src": "atlas:icons#heart"` (or a bound `$icon` holding such a string) shows a sprite from `assets/icons.atlas.json`:

```json
{ "palette": { ".": "transparent", "r": "#f83838" },
  "sprites": { "dot": [".r.", "rrr", ".r."] } }
```

## Lua

- Reads:
  - `mem.u8/u16/u24/s8/s16(addr)` and `mem.bytes(addr, n)` take SNES bus addresses (WRAM `$7E/$7F`, cart RAM by the cartridge's map, SA-1 I-RAM, GSU RAM).
  - `mem.sram(offset, n)` reads cart RAM by offset.
- Helpers: `bcd.byte`, `bcd.read`, `bits.test/field/count/list`, `text.ascii/decode`, `edge(name, cond)`, `emu.frame()`, `store.get/set` (per pack and game, 8 KiB), `pack.require("module")`, `log`.
- Pages: return `ui = { navigate = "battle" }` (or `{ back = true }`) when the game changes state, usually on an `edge(...)`. After a tap the companion holds such switches for 4 seconds.
- `update` gets `ui` (the companion's UI state, e.g. `ui.page`); it is `nil` before the first tap.
- Budgets: 1,000,000 instructions or 25 ms per call; string/table library work, sorting, long string compares, metatable hops and metamethod calls are charged. Weak keys are ignored. Strings over 256 bytes don't convert to numbers, and a result holds at most 100,000 values.
- Writes (`mem.write8/16/writeBytes`) work only inside the `actions.*` listed in `writes`, only to WRAM, and need `"memory-write"`, the "Packs can change games" setting, the player's yes for this game, and hardcore off. The bundled packs don't write.

## How bundled packs are installed and updated

The packs in `packs/` ship inside the APK. On every app start, `BundledPacks` checks each one inside the pack installer's lock:

- Not installed yet: it is installed.
- Installed, and the installed files are exactly what the APK installed last time (same fingerprint, recorded in `bundled-packs.json`): it is replaced whenever the bundled files differ. Bundled packs therefore update with the app, even without a `version` bump.
- Installed, but the player replaced it (an imported pack with the same `id`, so a different fingerprint): it is replaced only when the bundled `version` is strictly newer under semver precedence (`1.0.0` > `1.0.0-beta`; `1.10` > `1.9`).
- Deleted by the player: it stays deleted (even when a newer version ships) until the player reinstalls it from the pack chooser, or imports it again.
- Nothing is done when the app version and every bundled zip are unchanged since the last start.

So pack authors bump `version` when they want an update to replace players' own copies; plain fixes reach untouched copies anyway.

## Rules for bundled packs

- Text at least 12px (packs are scaled to fit smaller screens; `BundledPacksTest.fontsAreAtLeast12px`).
- Original art only: atlases, CSS shapes and palettes. No ripped sprites, fonts or graphics; `BundledPacksTest` allows only `.json`, `.lua` and `.css` files.
- No ROM data. A CRC32 is a number and may be committed.
- Every pack has `sample-snapshot.json` (screenshot tests), a native test (`engine/src/test/native/test_pack_<id>.c`, against fake memory), and a row in the ROM smoke test, which skips without ROMs.
- WRAM holds noise at power-on until the game clears it. A pack reports `ready = false` (and switches no pages) unless the values it reads are plausible for a running game; the ROM smoke test boots each game 8 times with different power-on fills to check this. Locally: `SD_SMOKE_BOOTS=64 SD_SMOKE_FRAMES=240 SD_SMOKE_ENTROPY=High build/native/test_pack_rom_smoke packs <rom dir> <tmp dir> [pack id]`.
