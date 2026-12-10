# SNES Duo

A Super Nintendo player for dual-screen Android handhelds. The game plays on one screen; the other screen shows a
companion built from a pack that reads the game's memory live: items, equipment, party, stats.

**No games are included, and none ever will be.** SNES Duo ships no ROMs, BIOS files or game art. Play your own
legally dumped cartridges.

## Features

- Games run on [bsnes](https://github.com/bsnes-emu/bsnes), including Super FX, SA-1 and the other coprocessor games.
- **A companion on the second screen**, from packs in the gba-duo format (layout, CSS and Lua). Packs for eight games
  are built in: The Legend of Zelda: A Link to the Past, Chrono Trigger, Super Metroid, Super Mario World,
  Super Mario RPG, Super Mario Kart, Super Castlevania IV and Yoshi's Island. Import more as .zip files. A pack can
  change game memory only after you allow it for that game, and a safety save state is made first.
- **A library** of your ROM folders (.sfc, .smc, .zip). On two screens the second one shows the selected game: its
  saves, its pack and its cover.
- **Saves:** battery saves written safely, 9 save-state slots, quick save and load hotkeys (Select + R1 / L1).
- **Rewind** (hold L2), **fast-forward** (hold R2, 2–4×), a quick menu on BACK, button remapping and hotkeys.
- **RetroAchievements** (casual/softcore), with unlock popups and an Achievements page in the quick menu.
- **Cover art** from ScreenScraper or an artwork folder (RetroArch thumbnails, ES-DE media or plain images).

## Supported devices

- Tested on the **AYN Thor** and the **Retroid Pocket Duo**.
- Should work on any dual-screen Android 11+ (API 30) arm64-v8a device. With one screen, games play without the
  companion.

## Installing

SNES Duo is installed by sideloading the APK from
[Releases](https://github.com/kirby-letsgo/snes-duo/releases). It isn't on Google Play or any other store.

1. On the device, download `snesduo-<version>.apk` from the latest release.
2. Optional, on a computer: check the download with `sha256sum -c --ignore-missing SHA256SUMS.txt`, and check that
   `apksigner verify --print-certs snesduo-<version>.apk` shows the certificate under
   [Release signing certificate](#release-signing-certificate).
3. Open the APK. Android asks once to allow your browser or file manager to install apps. Allow it, then install.
4. Open SNES Duo, add a ROM folder (Add ROM folder, or later Folders → Add ROM folder) and pick a game.

**Updates** from a newer release install over the old one and keep your saves.

**Debug builds** (CI artifacts or self-built) are a separate app, "SNES Duo (debug)" with a striped icon, and install
beside the release. Only a debug build made before 1.0.0 used the release's package name. If you have one, uninstall
it before installing a release ("App not installed" otherwise, since it's signed with a different key). Uninstalling
deletes everything that build kept: battery saves, save states, settings, imported packs, covers and the
RetroAchievements login. Your ROM folders aren't touched.

## Playing

- **BACK** (key or gesture) opens the quick menu: save/load state, fast-forward speed, Achievements, reset, quit
  (reset and quit ask first). On the library, press B twice to leave the app.
- Hold **R2** to fast-forward and **L2** to rewind (Settings → Rewind: on/off, 32/64/128 MB history).
- Hotkeys: hold **Select** and press **R1** to quick save, **L1** to quick load, **Left** / **Right** to change the
  slot. Select on its own still reaches the game. Change them in Settings → Button mapping and hotkeys.
- When a rewind or state load brought back different battery-save data, the previous battery save is backed up as
  `game.srm.bak` (in the game's save folder) before it is next written.
- In the library, **X** (or ⋮ › Companion pack) chooses a game's companion pack, and **Y** opens its game info,
  which leads to its game settings.
- Library → **Settings** for video, button mapping and hotkeys, RetroAchievements, companion-pack memory writes,
  cover art, and About (credits and licenses). Most changes apply from the next game launch. Covers are only
  looked for when you ask: after the first scan the library offers once, or use Settings › Cover art › Scrape library.

## Companion packs

A pack is a folder of layout, CSS and Lua. The [pack author guide](docs-packs/README.md) explains the format, the Lua
API and the widgets; the eight packs in [packs/](packs/) are worked examples.

## Privacy

SNES Duo has no accounts of its own, no ads and no analytics. It goes online only for:

- **RetroAchievements**, while you're logged in (Settings › RetroAchievements): your user name and token, the game's
  checksum, unlocks and rich presence. Achievement badges are downloaded from media.retroachievements.org.
- **ScreenScraper**, only when you ask for covers:
  - Scrape library, and ⋮ › Cover › Find on ScreenScraper, send the ROM's checksums, file name and size;
  - ⋮ › Cover › Search ScreenScraper by name… sends the text you type;
  - if you logged in to ScreenScraper (Settings › Cover art), every ScreenScraper request carries your user name and
    password, as ScreenScraper requires.

Games, saves and packs stay on the device. The RetroAchievements token and the ScreenScraper password are stored
encrypted with an Android Keystore key.

## Building

You need JDK 17, the Android SDK with NDK `27.2.12479018` and CMake `3.22.1`. Point Gradle at the SDK with
`ANDROID_HOME` or a `local.properties` containing `sdk.dir=...`.

```sh
git clone --recurse-submodules https://github.com/kirby-letsgo/snes-duo.git
./gradlew assembleDebug
```

Native unit tests (bsnes host) run on your computer (needs CMake and Ninja):

```sh
cmake -S engine/src/test/native -B build/native -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/native && ctest --test-dir build/native --output-on-failure
```

ScreenScraper developer credentials, if you have your own, go in `local.properties` as `screenscraper.devid` and
`screenscraper.devpassword`. Never commit them. Without them the ScreenScraper options are hidden. CI's debug builds
never have them.

Debug builds install as `com.kirbyletsgo.snesduo.debug` ("SNES Duo (debug)"), beside a release
(`com.kirbyletsgo.snesduo`).

### Release builds

`./gradlew assembleRelease` makes an R8-minified release APK. Without a release key it's unsigned
(`app-release-unsigned.apk`); that's what CI and forks build. To sign it locally, create `keystore.properties` at the
repo root (it's gitignored), and pass the version the tag would give (`scripts/release-version.sh vX.Y.Z` prints it).
Without the `-Psnesduo.*` flags, the build is version 0.1.0 / code 1:

```properties
storeFile=/absolute/path/to/your-release.jks
storePassword=your keystore password
keyAlias=your key alias
keyPassword=your key password
```

```sh
scripts/release-version.sh v1.0.0   # name=1.0.0 code=1000099 prerelease=false
./gradlew assembleRelease -Psnesduo.versionName=1.0.0 -Psnesduo.versionCode=1000099
```

Releases come from tags. Wait for CI to pass on `main`, then push a tag `vX.Y.Z` (or `vX.Y.Z-rc.N` for a
pre-release). `.github/workflows/release.yml` then:

1. sets versionName from the tag, and versionCode to `X*1000000 + Y*10000 + Z*100 + 99` (`+ N` for a release
   candidate);
2. builds the signed APK;
3. checks that it's signed with the certificate below (the repository variable `RELEASE_CERT_SHA256`);
4. drafts a GitHub Release with the APK, the pack zips, the complete source including bsnes, the R8 mapping, the
   unstripped native library and `SHA256SUMS.txt`.

The key and the ScreenScraper developer credentials come from the `release` environment's secrets:
`SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`,
`SCREENSCRAPER_DEVID` and `SCREENSCRAPER_DEVPASSWORD`. Only version tags can read them. Forks without them get an
unsigned build without ScreenScraper, and no release.
`scripts/collect-release.sh` assembles the same files from a local build. Only the repository admin can create,
move or delete `v*` tags (a tag ruleset).

## Credits and thanks

- [bsnes](https://github.com/bsnes-emu/bsnes) by byuu/Near and contributors runs the games (GPL v3). It includes
  [SameBoy](https://github.com/LIJI32/SameBoy) by Lior Halphon (MIT) for Super Game Boy, Igor Pavlov's
  [LZMA SDK](https://www.7-zip.org/sdk.html) (public domain), the libretro API header by the RetroArch team (MIT),
  and Shay Green's (blargg) SPC_DSP sound core and snes_ntsc filter (LGPL 2.1 or later, used under GPL v3).
- [gba-duo](https://github.com/khumam/gba-duo) by khumam is the inspiration for SNES Duo and the origin of its
  companion pack format and of code adapted from it (GPL v3).
- [Lua](https://www.lua.org) (Lua.org, PUC-Rio, MIT) runs companion-pack scripts.
- [rcheevos](https://github.com/RetroAchievements/rcheevos) (RetroAchievements.org, MIT) runs the achievements.
  Thanks to [RetroAchievements](https://retroachievements.org) and its community for the achievement sets and the
  server.
- [LZ4](https://github.com/lz4/lz4) by Yann Collet (BSD 2-Clause) compresses the rewind history.
- [ScreenScraper](https://www.screenscraper.fr) provides the cover-art database.
- [OkHttp and Okio](https://square.github.io/okhttp/) (Square), Android Jetpack (Google and the Android Open Source
  Project) and Kotlin with kotlinx.coroutines (JetBrains) are Apache 2.0.
- The [Public Suffix List](https://publicsuffix.org) (Mozilla and contributors), bundled in OkHttp, is MPL 2.0.
- The bundled packs build on public RAM research:
  - [Data Crystal](https://datacrystal.tcrf.net), [TASVideos](https://tasvideos.org) and
    [SMW Central](https://www.smwcentral.net);
  - for Super Metroid: P.JBoy's and Kejardon's RAM maps,
    [sm-json-data](https://github.com/vg-json-data/sm-json-data),
    [VARIA Randomizer](https://github.com/theonlydude/RandomMetroidSolver) and robob27's EmoTracker autotracking;
  - for A Link to the Past: [z3randomizer](https://github.com/KatDevsGames/z3randomizer) and
    [snesrev/zelda3](https://github.com/snesrev/zelda3);
  - for Yoshi's Island: brunovalads's disassembly and Arnethegreat's practice hack;
  - for Super Mario Kart: guiguilegui's Lua scripts and smkdan's notes;
  - for Super Castlevania IV: Almar's Guides' Pro Action Replay codes.

[NOTICE](NOTICE) lists every third-party component with its license, including the smaller pieces inside bsnes and
rcheevos. The app's Settings › About › Credits & licenses screen lists the components and research sources with the
full license texts.

## License

GPL v3: see [LICENSE](LICENSE). The complete source of every release, the bsnes submodule included, is attached to
that release as `snesduo-<version>-source.tar.gz`.

SNES Duo is a fan project, not affiliated with or endorsed by Nintendo. Super Nintendo, SNES and all game names are
trademarks of their respective owners.
