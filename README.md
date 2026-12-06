# SNES Duo

A Super Nintendo player for dual-screen Android handhelds (AYN Thor, Retroid Pocket Duo and other
dual-screen Android 11+ arm64 devices). The game plays on one screen; the other screen shows a
companion built from a pack that reads the game's memory live.

**No games are included.** Use your own legally dumped ROMs.

Add a ROM folder in the library (Folders → Add); games are scanned from .sfc/.smc/.zip.

## Playing

- **BACK** (key or gesture) opens the quick menu: save/load state, fast-forward speed, aspect, reset, quit.
- Hold **R2** to fast-forward.
- Hold **L2** to rewind (Settings → Rewind: on/off, 32/64/128 MB history).
- When a rewind or state load brought back different battery-save data, the previous battery save is backed up as `game.srm.bak` (in the game's save folder) before it is next written.
- Library → **Settings** for button mapping and hotkeys; changes apply from the next game launch.

## Building

You need JDK 17, the Android SDK with NDK `27.2.12479018` and CMake `3.22.1`. Point Gradle at the
SDK with `ANDROID_HOME` or a `local.properties` containing `sdk.dir=...`.

```sh
git clone --recurse-submodules <this repo>
./gradlew assembleDebug
```

Native unit tests (bsnes host) run on your computer (needs CMake and Ninja):

```sh
cmake -S engine/src/test/native -B build/native -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/native && ctest --test-dir build/native --output-on-failure
```

## Thanks

- [bsnes](https://github.com/bsnes-emu/bsnes) by byuu/Near and contributors runs the games (GPL v3).
- [gba-duo](https://github.com/khumam/gba-duo) by khumam is the inspiration for SNES Duo and the
  origin of its companion pack format (GPL v3).

## License

GPL v3 — see [LICENSE](LICENSE). SNES Duo is a fan project, not affiliated with or endorsed by
Nintendo. Super Nintendo and all game names are trademarks of their respective owners.
